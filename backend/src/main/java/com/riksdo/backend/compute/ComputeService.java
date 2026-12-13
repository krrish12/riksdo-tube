package com.riksdo.backend.compute;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.io.InputStream;
import java.io.IOException;
import java.nio.file.Path;

@Service
public class ComputeService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final String workerToken;
    private final ComputeArtifactStorage artifactStorage;

    public ComputeService(JdbcTemplate jdbc, ObjectMapper mapper,
                          @Value("${riksdo.compute.worker-token:}") String workerToken,
                          ComputeArtifactStorage artifactStorage) {
        this.jdbc = jdbc; this.mapper = mapper; this.workerToken = workerToken; this.artifactStorage = artifactStorage;
    }

    public void authorizeWorker(String header) {
        if (workerToken.isBlank()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Compute worker registration is not configured");
        String supplied = header != null && header.startsWith("Bearer ") ? header.substring(7) : "";
        if (!MessageDigest.isEqual(workerToken.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                                   supplied.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid compute worker token");
    }

    public Map<String,Object> status() {
        Integer online = jdbc.queryForObject("SELECT count(*) FROM compute_workers WHERE status='ONLINE' AND last_heartbeat_at > now() - interval '90 seconds'", Integer.class);
        Integer queued = jdbc.queryForObject("SELECT count(*) FROM compute_jobs WHERE status='QUEUED'", Integer.class);
        Integer running = jdbc.queryForObject("SELECT count(*) FROM compute_jobs WHERE status='RUNNING'", Integer.class);
        List<Map<String,Object>> workers = jdbc.queryForList("SELECT worker_id,display_name,status,capabilities,hardware,last_heartbeat_at FROM compute_workers ORDER BY updated_at DESC");
        Boolean gpuReady = jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM compute_workers " +
            "WHERE status='ONLINE' " +
            "AND last_heartbeat_at > now() - interval '90 seconds' " +
            "AND capabilities @> jsonb_build_array('text_to_video') " +
            "AND hardware->>'cuda_available' = 'true' " +
            "AND hardware->>'loaded_model' = ? " +
            "AND CASE WHEN hardware->>'gpu_vram_gib' ~ '^[0-9]+([.][0-9]+)?$' " +
            "THEN (hardware->>'gpu_vram_gib')::numeric >= 24 ELSE FALSE END)",
            Boolean.class, "Wan-AI/Wan2.2-TI2V-5B");
        return Map.of("platform","RIKSDO Compute Lab","online_workers",online,"queued_jobs",queued,"running_jobs",running,"workers",workers,"gpu_generation_ready",Boolean.TRUE.equals(gpuReady));
    }

    @Transactional
    public Map<String,Object> register(String id, String name, List<String> capabilities, JsonNode hardware) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{3,100}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid worker ID");
        String caps = json(capabilities == null ? List.of() : capabilities);
        String hw = json(hardware == null ? mapper.createObjectNode() : hardware);
        jdbc.update("""
            INSERT INTO compute_workers(worker_id,display_name,status,capabilities,hardware,last_heartbeat_at,updated_at)
            VALUES (?,?,'ONLINE',?::jsonb,?::jsonb,now(),now())
            ON CONFLICT(worker_id) DO UPDATE SET display_name=EXCLUDED.display_name,status='ONLINE',
            capabilities=EXCLUDED.capabilities,hardware=EXCLUDED.hardware,last_heartbeat_at=now(),updated_at=now()
            """, id,name,caps,hw);
        return Map.of("registered",true,"worker_id",id,"status","ONLINE","heartbeat_interval_seconds",30);
    }

    @Transactional
    public Map<String,Object> heartbeat(String id, JsonNode hardware) {
        int changed = jdbc.update("UPDATE compute_workers SET status='ONLINE',last_heartbeat_at=now(),updated_at=now(),hardware=COALESCE(?::jsonb,hardware) WHERE worker_id=?",
            hardware == null ? null : json(hardware),id);
        if (changed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Worker is not registered");
        return Map.of("worker_id",id,"status","ONLINE","server_time",Instant.now().toString());
    }

    @Transactional
    public Map<String,Object> submit(UUID userId, String modality, JsonNode payload) {
        if (!Set.of("text_to_video","image_to_video","vision","speech_to_text","text_to_speech","python").contains(modality))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Unsupported compute modality");
        if (payload == null || !payload.isObject()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Job payload must be a JSON object");
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO compute_jobs(job_id,user_id,modality,payload) VALUES (?, ?, ?, ?::jsonb)",id,userId,modality,json(payload));
        return Map.of("job_id",id.toString(),"status","QUEUED","modality",modality);
    }

    @Transactional
    public Map<String,Object> claim(String workerId, List<String> capabilities) {
        ensureWorker(workerId);
        List<String> supported = capabilities == null ? List.of() : capabilities.stream()
            .filter(v -> v != null && v.matches("[a-z_]{1,40}")).distinct().toList();
        if (supported.isEmpty()) { Map<String,Object> idle = new LinkedHashMap<>(); idle.put("job", null); idle.put("status", "IDLE"); return idle; }
        String placeholders = String.join(",", Collections.nCopies(supported.size(), "?"));
        String sql = "SELECT job_id,modality,payload FROM compute_jobs WHERE status='QUEUED' AND modality IN (" +
            placeholders + ") ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED";
        List<Map<String,Object>> rows=jdbc.queryForList(sql, supported.toArray());
        if(rows.isEmpty()) { Map<String,Object> idle = new LinkedHashMap<>(); idle.put("job", null); idle.put("status", "IDLE"); return idle; }
        Map<String,Object> row=rows.get(0);
        UUID id=(UUID)row.get("job_id");
        JsonNode payload = readJson(row.get("payload"));
        if (payload == null || !payload.isObject()) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Queued compute job has an invalid JSON payload");
        }
        jdbc.update("UPDATE compute_jobs SET status='RUNNING',worker_id=?,claimed_at=now() WHERE job_id=?",workerId,id);
        return Map.of("status","CLAIMED","job",Map.of("job_id",id.toString(),"modality",row.get("modality"),"payload",payload));
    }

    @Transactional
    public Map<String,Object> storeArtifact(String workerId, UUID jobId, InputStream mp4, long size) {
        ensureWorker(workerId);
        Integer owned = jdbc.queryForObject("SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND modality='text_to_video'", Integer.class, jobId, workerId);
        if (owned == null || owned == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Job is not running on this worker");
        try {
            Map<String,Object> artifact = artifactStorage.save(jobId, mp4, size);
            jdbc.update("UPDATE compute_jobs SET result=COALESCE(result,'{}'::jsonb) || ?::jsonb WHERE job_id=? AND worker_id=?",
                json(artifact), jobId, workerId);
            return artifact;
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store generated video.");
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
    }

    @Transactional
    public Map<String,Object> complete(String workerId, UUID jobId, JsonNode result) {
        ensureWorker(workerId);
        if (result != null && !result.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Job result must be a JSON object");
        }
        Integer videoJob = jdbc.queryForObject(
            "SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND modality='text_to_video'",
            Integer.class, jobId, workerId);
        if (videoJob != null && videoJob > 0) {
            Integer artifactRecorded = jdbc.queryForObject(
                "SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND COALESCE(result,'{}'::jsonb) ->> 'artifact_path' IS NOT NULL",
                Integer.class, jobId, workerId);
            if (artifactRecorded == null || artifactRecorded == 0 || artifactStorage.resolve(jobId) == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A stored MP4 artifact is required before completing a video job");
            }
        }
        int n=jdbc.update("UPDATE compute_jobs SET status='SUCCEEDED',result=?::jsonb || COALESCE(result,'{}'::jsonb),completed_at=now() WHERE job_id=? AND worker_id=? AND status='RUNNING' AND (modality <> 'text_to_video' OR COALESCE(result,'{}'::jsonb) ->> 'artifact_path' IS NOT NULL)",
            json(result == null ? mapper.createObjectNode() : result),jobId,workerId);
        if(n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Job is not running on this worker");
        return Map.of("job_id",jobId.toString(),"status","SUCCEEDED");
    }

    @Transactional
    public Map<String,Object> fail(String workerId, UUID jobId, String error) {
        ensureWorker(workerId);
        int n=jdbc.update("UPDATE compute_jobs SET status='FAILED',error_message=?,completed_at=now() WHERE job_id=? AND worker_id=? AND status='RUNNING'",
            error,jobId,workerId);
        if(n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Job is not running on this worker");
        return Map.of("job_id",jobId.toString(),"status","FAILED");
    }

    public Map<String,Object> job(UUID id, UUID userId) {
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT job_id,modality,status,payload,result,error_message,created_at,claimed_at,completed_at FROM compute_jobs WHERE job_id=? AND user_id=?",id,userId);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Compute job not found");
        Map<String,Object> row = new LinkedHashMap<>(rows.get(0));
        Object result = row.get("result");
        if (result != null) {
            try {
                JsonNode resultNode = result instanceof Map<?,?>
                    ? mapper.valueToTree(result)
                    : mapper.readTree(result.toString());
                if (resultNode != null && resultNode.hasNonNull("artifact_path")) {
                    row.remove("result");
                    row.put("video_available", artifactStorage.resolve(id) != null);
                    row.put("video_url", "/api/v1/compute/jobs/" + id + "/video");
                }
            } catch (Exception ignored) { }
        }
        return row;
    }

    public Path downloadArtifact(UUID id, UUID userId) {
        Integer owned = jdbc.queryForObject("SELECT count(*) FROM compute_jobs WHERE job_id=? AND user_id=?", Integer.class, id, userId);
        if (owned == null || owned == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Compute job not found");
        Path path = artifactStorage.resolve(id);
        if (path == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Generated video is not available on this server. It may have expired after a restart.");
        return path;
    }

    private void ensureWorker(String id) {
        Integer n=jdbc.queryForObject("SELECT count(*) FROM compute_workers WHERE worker_id=? AND status='ONLINE' AND last_heartbeat_at > now() - interval '90 seconds'",Integer.class,id);
        if(n==null || n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Worker is offline; register or heartbeat first");
    }
    private JsonNode readJson(Object value) {
        if (value == null) return null;
        try {
            if (value instanceof JsonNode node) return node;
            if (value instanceof Map<?,?>) return mapper.valueToTree(value);
            return mapper.readTree(value.toString());
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Stored compute job JSON is invalid");
        }
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); } catch(Exception e) { throw new IllegalArgumentException("Cannot encode JSON",e); }
    }
}
                  AND (hardware->>'gpu_vram_gib')::numeric >= 24
            )
            """, Boolean.class, "Wan-AI/Wan2.2-TI2V-5B");
        return Map.of("platform","RIKSDO Compute Lab","online_workers",online,"queued_jobs",queued,"running_jobs",running,"workers",workers,"gpu_generation_ready",Boolean.TRUE.equals(gpuReady));
    }

    @Transactional
    public Map<String,Object> register(String id, String name, List<String> capabilities, JsonNode hardware) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{3,100}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid worker ID");
        String caps = json(capabilities == null ? List.of() : capabilities);
        String hw = json(hardware == null ? mapper.createObjectNode() : hardware);
        jdbc.update("""
            INSERT INTO compute_workers(worker_id,display_name,status,capabilities,hardware,last_heartbeat_at,updated_at)
            VALUES (?,?,'ONLINE',?::jsonb,?::jsonb,now(),now())
            ON CONFLICT(worker_id) DO UPDATE SET display_name=EXCLUDED.display_name,status='ONLINE',
            capabilities=EXCLUDED.capabilities,hardware=EXCLUDED.hardware,last_heartbeat_at=now(),updated_at=now()
            """, id,name,caps,hw);
        return Map.of("registered",true,"worker_id",id,"status","ONLINE","heartbeat_interval_seconds",30);
    }

    @Transactional
    public Map<String,Object> heartbeat(String id, JsonNode hardware) {
        int changed = jdbc.update("UPDATE compute_workers SET status='ONLINE',last_heartbeat_at=now(),updated_at=now(),hardware=COALESCE(?::jsonb,hardware) WHERE worker_id=?",
            hardware == null ? null : json(hardware),id);
        if (changed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Worker is not registered");
        return Map.of("worker_id",id,"status","ONLINE","server_time",Instant.now().toString());
    }

    @Transactional
    public Map<String,Object> submit(UUID userId, String modality, JsonNode payload) {
        if (!Set.of("text_to_video","image_to_video","vision","speech_to_text","text_to_speech","python").contains(modality))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Unsupported compute modality");
        if (payload == null || !payload.isObject()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Job payload must be a JSON object");
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO compute_jobs(job_id,user_id,modality,payload) VALUES (?, ?, ?, ?::jsonb)",id,userId,modality,json(payload));
        return Map.of("job_id",id.toString(),"status","QUEUED","modality",modality);
    }

    @Transactional
    public Map<String,Object> claim(String workerId, List<String> capabilities) {
        ensureWorker(workerId);
        List<String> supported = capabilities == null ? List.of() : capabilities.stream()
            .filter(v -> v != null && v.matches("[a-z_]{1,40}")).distinct().toList();
        if (supported.isEmpty()) { Map<String,Object> idle = new LinkedHashMap<>(); idle.put("job", null); idle.put("status", "IDLE"); return idle; }
        String placeholders = String.join(",", Collections.nCopies(supported.size(), "?"));
        String sql = "SELECT job_id,modality,payload FROM compute_jobs WHERE status='QUEUED' AND modality IN (" +
            placeholders + ") ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED";
        List<Map<String,Object>> rows=jdbc.queryForList(sql, supported.toArray());
        if(rows.isEmpty()) { Map<String,Object> idle = new LinkedHashMap<>(); idle.put("job", null); idle.put("status", "IDLE"); return idle; }
        Map<String,Object> row=rows.get(0);
        UUID id=(UUID)row.get("job_id");
        JsonNode payload = readJson(row.get("payload"));
        if (payload == null || !payload.isObject()) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Queued compute job has an invalid JSON payload");
        }
        jdbc.update("UPDATE compute_jobs SET status='RUNNING',worker_id=?,claimed_at=now() WHERE job_id=?",workerId,id);
        return Map.of("status","CLAIMED","job",Map.of("job_id",id.toString(),"modality",row.get("modality"),"payload",payload));
    }

    @Transactional
    public Map<String,Object> storeArtifact(String workerId, UUID jobId, InputStream mp4, long size) {
        ensureWorker(workerId);
        Integer owned = jdbc.queryForObject("SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND modality='text_to_video'", Integer.class, jobId, workerId);
        if (owned == null || owned == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Job is not running on this worker");
        try {
            Map<String,Object> artifact = artifactStorage.save(jobId, mp4, size);
            jdbc.update("UPDATE compute_jobs SET result=COALESCE(result,'{}'::jsonb) || ?::jsonb WHERE job_id=? AND worker_id=?",
                json(artifact), jobId, workerId);
            return artifact;
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store generated video.");
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
    }

    @Transactional
    public Map<String,Object> complete(String workerId, UUID jobId, JsonNode result) {
        ensureWorker(workerId);
        if (result != null && !result.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Job result must be a JSON object");
        }
        Integer videoJob = jdbc.queryForObject(
            "SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND modality='text_to_video'",
            Integer.class, jobId, workerId);
        if (videoJob != null && videoJob > 0) {
            Integer artifactRecorded = jdbc.queryForObject(
                "SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND COALESCE(result,'{}'::jsonb) ->> 'artifact_path' IS NOT NULL",
                Integer.class, jobId, workerId);
            if (artifactRecorded == null || artifactRecorded == 0 || artifactStorage.resolve(jobId) == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A stored MP4 artifact is required before completing a video job");
            }
        }
        int n=jdbc.update("UPDATE compute_jobs SET status='SUCCEEDED',result=?::jsonb || COALESCE(result,'{}'::jsonb),completed_at=now() WHERE job_id=? AND worker_id=? AND status='RUNNING' AND (modality <> 'text_to_video' OR COALESCE(result,'{}'::jsonb) ->> 'artifact_path' IS NOT NULL)",
            json(result == null ? mapper.createObjectNode() : result),jobId,workerId);
        if(n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Job is not running on this worker");
        return Map.of("job_id",jobId.toString(),"status","SUCCEEDED");
    }

    @Transactional
    public Map<String,Object> fail(String workerId, UUID jobId, String error) {
        ensureWorker(workerId);
        int n=jdbc.update("UPDATE compute_jobs SET status='FAILED',error_message=?,completed_at=now() WHERE job_id=? AND worker_id=? AND status='RUNNING'",
            error,jobId,workerId);
        if(n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Job is not running on this worker");
        return Map.of("job_id",jobId.toString(),"status","FAILED");
    }

    public Map<String,Object> job(UUID id, UUID userId) {
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT job_id,modality,status,payload,result,error_message,created_at,claimed_at,completed_at FROM compute_jobs WHERE job_id=? AND user_id=?",id,userId);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Compute job not found");
        Map<String,Object> row = new LinkedHashMap<>(rows.get(0));
        Object result = row.get("result");
        if (result != null) {
            try {
                JsonNode resultNode = result instanceof Map<?,?>
                    ? mapper.valueToTree(result)
                    : mapper.readTree(result.toString());
                if (resultNode != null && resultNode.hasNonNull("artifact_path")) {
                    row.remove("result");
                    row.put("video_available", artifactStorage.resolve(id) != null);
                    row.put("video_url", "/api/v1/compute/jobs/" + id + "/video");
                }
            } catch (Exception ignored) { }
        }
        return row;
    }

    public Path downloadArtifact(UUID id, UUID userId) {
        Integer owned = jdbc.queryForObject("SELECT count(*) FROM compute_jobs WHERE job_id=? AND user_id=?", Integer.class, id, userId);
        if (owned == null || owned == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Compute job not found");
        Path path = artifactStorage.resolve(id);
        if (path == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Generated video is not available on this server. It may have expired after a restart.");
        return path;
    }

    private void ensureWorker(String id) {
        Integer n=jdbc.queryForObject("SELECT count(*) FROM compute_workers WHERE worker_id=? AND status='ONLINE' AND last_heartbeat_at > now() - interval '90 seconds'",Integer.class,id);
        if(n==null || n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Worker is offline; register or heartbeat first");
    }
    private JsonNode readJson(Object value) {
        if (value == null) return null;
        try {
            if (value instanceof JsonNode node) return node;
            if (value instanceof Map<?,?>) return mapper.valueToTree(value);
            return mapper.readTree(value.toString());
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Stored compute job JSON is invalid");
        }
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); } catch(Exception e) { throw new IllegalArgumentException("Cannot encode JSON",e); }
    }
} " +
            "THEN (hardware->>'gpu_vram_gib')::numeric >= 24 ELSE false END)",
            Boolean.class, "Wan-AI/Wan2.2-TI2V-5B");
        return Map.of("platform","RIKSDO Compute Lab","online_workers",online,"queued_jobs",queued,"running_jobs",running,"workers",workers,"gpu_generation_ready",Boolean.TRUE.equals(gpuReady));
    }

    @Transactional
    public Map<String,Object> register(String id, String name, List<String> capabilities, JsonNode hardware) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{3,100}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid worker ID");
        String caps = json(capabilities == null ? List.of() : capabilities);
        String hw = json(hardware == null ? mapper.createObjectNode() : hardware);
        jdbc.update("""
            INSERT INTO compute_workers(worker_id,display_name,status,capabilities,hardware,last_heartbeat_at,updated_at)
            VALUES (?,?,'ONLINE',?::jsonb,?::jsonb,now(),now())
            ON CONFLICT(worker_id) DO UPDATE SET display_name=EXCLUDED.display_name,status='ONLINE',
            capabilities=EXCLUDED.capabilities,hardware=EXCLUDED.hardware,last_heartbeat_at=now(),updated_at=now()
            """, id,name,caps,hw);
        return Map.of("registered",true,"worker_id",id,"status","ONLINE","heartbeat_interval_seconds",30);
    }

    @Transactional
    public Map<String,Object> heartbeat(String id, JsonNode hardware) {
        int changed = jdbc.update("UPDATE compute_workers SET status='ONLINE',last_heartbeat_at=now(),updated_at=now(),hardware=COALESCE(?::jsonb,hardware) WHERE worker_id=?",
            hardware == null ? null : json(hardware),id);
        if (changed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Worker is not registered");
        return Map.of("worker_id",id,"status","ONLINE","server_time",Instant.now().toString());
    }

    @Transactional
    public Map<String,Object> submit(UUID userId, String modality, JsonNode payload) {
        if (!Set.of("text_to_video","image_to_video","vision","speech_to_text","text_to_speech","python").contains(modality))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Unsupported compute modality");
        if (payload == null || !payload.isObject()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Job payload must be a JSON object");
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO compute_jobs(job_id,user_id,modality,payload) VALUES (?, ?, ?, ?::jsonb)",id,userId,modality,json(payload));
        return Map.of("job_id",id.toString(),"status","QUEUED","modality",modality);
    }

    @Transactional
    public Map<String,Object> claim(String workerId, List<String> capabilities) {
        ensureWorker(workerId);
        List<String> supported = capabilities == null ? List.of() : capabilities.stream()
            .filter(v -> v != null && v.matches("[a-z_]{1,40}")).distinct().toList();
        if (supported.isEmpty()) { Map<String,Object> idle = new LinkedHashMap<>(); idle.put("job", null); idle.put("status", "IDLE"); return idle; }
        String placeholders = String.join(",", Collections.nCopies(supported.size(), "?"));
        String sql = "SELECT job_id,modality,payload FROM compute_jobs WHERE status='QUEUED' AND modality IN (" +
            placeholders + ") ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED";
        List<Map<String,Object>> rows=jdbc.queryForList(sql, supported.toArray());
        if(rows.isEmpty()) { Map<String,Object> idle = new LinkedHashMap<>(); idle.put("job", null); idle.put("status", "IDLE"); return idle; }
        Map<String,Object> row=rows.get(0);
        UUID id=(UUID)row.get("job_id");
        JsonNode payload = readJson(row.get("payload"));
        if (payload == null || !payload.isObject()) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Queued compute job has an invalid JSON payload");
        }
        jdbc.update("UPDATE compute_jobs SET status='RUNNING',worker_id=?,claimed_at=now() WHERE job_id=?",workerId,id);
        return Map.of("status","CLAIMED","job",Map.of("job_id",id.toString(),"modality",row.get("modality"),"payload",payload));
    }

    @Transactional
    public Map<String,Object> storeArtifact(String workerId, UUID jobId, InputStream mp4, long size) {
        ensureWorker(workerId);
        Integer owned = jdbc.queryForObject("SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND modality='text_to_video'", Integer.class, jobId, workerId);
        if (owned == null || owned == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Job is not running on this worker");
        try {
            Map<String,Object> artifact = artifactStorage.save(jobId, mp4, size);
            jdbc.update("UPDATE compute_jobs SET result=COALESCE(result,'{}'::jsonb) || ?::jsonb WHERE job_id=? AND worker_id=?",
                json(artifact), jobId, workerId);
            return artifact;
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store generated video.");
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
    }

    @Transactional
    public Map<String,Object> complete(String workerId, UUID jobId, JsonNode result) {
        ensureWorker(workerId);
        if (result != null && !result.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Job result must be a JSON object");
        }
        Integer videoJob = jdbc.queryForObject(
            "SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND modality='text_to_video'",
            Integer.class, jobId, workerId);
        if (videoJob != null && videoJob > 0) {
            Integer artifactRecorded = jdbc.queryForObject(
                "SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND COALESCE(result,'{}'::jsonb) ->> 'artifact_path' IS NOT NULL",
                Integer.class, jobId, workerId);
            if (artifactRecorded == null || artifactRecorded == 0 || artifactStorage.resolve(jobId) == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A stored MP4 artifact is required before completing a video job");
            }
        }
        int n=jdbc.update("UPDATE compute_jobs SET status='SUCCEEDED',result=?::jsonb || COALESCE(result,'{}'::jsonb),completed_at=now() WHERE job_id=? AND worker_id=? AND status='RUNNING' AND (modality <> 'text_to_video' OR COALESCE(result,'{}'::jsonb) ->> 'artifact_path' IS NOT NULL)",
            json(result == null ? mapper.createObjectNode() : result),jobId,workerId);
        if(n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Job is not running on this worker");
        return Map.of("job_id",jobId.toString(),"status","SUCCEEDED");
    }

    @Transactional
    public Map<String,Object> fail(String workerId, UUID jobId, String error) {
        ensureWorker(workerId);
        int n=jdbc.update("UPDATE compute_jobs SET status='FAILED',error_message=?,completed_at=now() WHERE job_id=? AND worker_id=? AND status='RUNNING'",
            error,jobId,workerId);
        if(n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Job is not running on this worker");
        return Map.of("job_id",jobId.toString(),"status","FAILED");
    }

    public Map<String,Object> job(UUID id, UUID userId) {
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT job_id,modality,status,payload,result,error_message,created_at,claimed_at,completed_at FROM compute_jobs WHERE job_id=? AND user_id=?",id,userId);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Compute job not found");
        Map<String,Object> row = new LinkedHashMap<>(rows.get(0));
        Object result = row.get("result");
        if (result != null) {
            try {
                JsonNode resultNode = result instanceof Map<?,?>
                    ? mapper.valueToTree(result)
                    : mapper.readTree(result.toString());
                if (resultNode != null && resultNode.hasNonNull("artifact_path")) {
                    row.remove("result");
                    row.put("video_available", artifactStorage.resolve(id) != null);
                    row.put("video_url", "/api/v1/compute/jobs/" + id + "/video");
                }
            } catch (Exception ignored) { }
        }
        return row;
    }

    public Path downloadArtifact(UUID id, UUID userId) {
        Integer owned = jdbc.queryForObject("SELECT count(*) FROM compute_jobs WHERE job_id=? AND user_id=?", Integer.class, id, userId);
        if (owned == null || owned == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Compute job not found");
        Path path = artifactStorage.resolve(id);
        if (path == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Generated video is not available on this server. It may have expired after a restart.");
        return path;
    }

    private void ensureWorker(String id) {
        Integer n=jdbc.queryForObject("SELECT count(*) FROM compute_workers WHERE worker_id=? AND status='ONLINE' AND last_heartbeat_at > now() - interval '90 seconds'",Integer.class,id);
        if(n==null || n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Worker is offline; register or heartbeat first");
    }
    private JsonNode readJson(Object value) {
        if (value == null) return null;
        try {
            if (value instanceof JsonNode node) return node;
            if (value instanceof Map<?,?>) return mapper.valueToTree(value);
            return mapper.readTree(value.toString());
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Stored compute job JSON is invalid");
        }
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); } catch(Exception e) { throw new IllegalArgumentException("Cannot encode JSON",e); }
    }
}
                  AND (hardware->>'gpu_vram_gib')::numeric >= 24
            )
            """, Boolean.class, "Wan-AI/Wan2.2-TI2V-5B");
        return Map.of("platform","RIKSDO Compute Lab","online_workers",online,"queued_jobs",queued,"running_jobs",running,"workers",workers,"gpu_generation_ready",Boolean.TRUE.equals(gpuReady));
    }

    @Transactional
    public Map<String,Object> register(String id, String name, List<String> capabilities, JsonNode hardware) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{3,100}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid worker ID");
        String caps = json(capabilities == null ? List.of() : capabilities);
        String hw = json(hardware == null ? mapper.createObjectNode() : hardware);
        jdbc.update("""
            INSERT INTO compute_workers(worker_id,display_name,status,capabilities,hardware,last_heartbeat_at,updated_at)
            VALUES (?,?,'ONLINE',?::jsonb,?::jsonb,now(),now())
            ON CONFLICT(worker_id) DO UPDATE SET display_name=EXCLUDED.display_name,status='ONLINE',
            capabilities=EXCLUDED.capabilities,hardware=EXCLUDED.hardware,last_heartbeat_at=now(),updated_at=now()
            """, id,name,caps,hw);
        return Map.of("registered",true,"worker_id",id,"status","ONLINE","heartbeat_interval_seconds",30);
    }

    @Transactional
    public Map<String,Object> heartbeat(String id, JsonNode hardware) {
        int changed = jdbc.update("UPDATE compute_workers SET status='ONLINE',last_heartbeat_at=now(),updated_at=now(),hardware=COALESCE(?::jsonb,hardware) WHERE worker_id=?",
            hardware == null ? null : json(hardware),id);
        if (changed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Worker is not registered");
        return Map.of("worker_id",id,"status","ONLINE","server_time",Instant.now().toString());
    }

    @Transactional
    public Map<String,Object> submit(UUID userId, String modality, JsonNode payload) {
        if (!Set.of("text_to_video","image_to_video","vision","speech_to_text","text_to_speech","python").contains(modality))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Unsupported compute modality");
        if (payload == null || !payload.isObject()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Job payload must be a JSON object");
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO compute_jobs(job_id,user_id,modality,payload) VALUES (?, ?, ?, ?::jsonb)",id,userId,modality,json(payload));
        return Map.of("job_id",id.toString(),"status","QUEUED","modality",modality);
    }

    @Transactional
    public Map<String,Object> claim(String workerId, List<String> capabilities) {
        ensureWorker(workerId);
        List<String> supported = capabilities == null ? List.of() : capabilities.stream()
            .filter(v -> v != null && v.matches("[a-z_]{1,40}")).distinct().toList();
        if (supported.isEmpty()) { Map<String,Object> idle = new LinkedHashMap<>(); idle.put("job", null); idle.put("status", "IDLE"); return idle; }
        String placeholders = String.join(",", Collections.nCopies(supported.size(), "?"));
        String sql = "SELECT job_id,modality,payload FROM compute_jobs WHERE status='QUEUED' AND modality IN (" +
            placeholders + ") ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED";
        List<Map<String,Object>> rows=jdbc.queryForList(sql, supported.toArray());
        if(rows.isEmpty()) { Map<String,Object> idle = new LinkedHashMap<>(); idle.put("job", null); idle.put("status", "IDLE"); return idle; }
        Map<String,Object> row=rows.get(0);
        UUID id=(UUID)row.get("job_id");
        JsonNode payload = readJson(row.get("payload"));
        if (payload == null || !payload.isObject()) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Queued compute job has an invalid JSON payload");
        }
        jdbc.update("UPDATE compute_jobs SET status='RUNNING',worker_id=?,claimed_at=now() WHERE job_id=?",workerId,id);
        return Map.of("status","CLAIMED","job",Map.of("job_id",id.toString(),"modality",row.get("modality"),"payload",payload));
    }

    @Transactional
    public Map<String,Object> storeArtifact(String workerId, UUID jobId, InputStream mp4, long size) {
        ensureWorker(workerId);
        Integer owned = jdbc.queryForObject("SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND modality='text_to_video'", Integer.class, jobId, workerId);
        if (owned == null || owned == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Job is not running on this worker");
        try {
            Map<String,Object> artifact = artifactStorage.save(jobId, mp4, size);
            jdbc.update("UPDATE compute_jobs SET result=COALESCE(result,'{}'::jsonb) || ?::jsonb WHERE job_id=? AND worker_id=?",
                json(artifact), jobId, workerId);
            return artifact;
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store generated video.");
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
    }

    @Transactional
    public Map<String,Object> complete(String workerId, UUID jobId, JsonNode result) {
        ensureWorker(workerId);
        if (result != null && !result.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Job result must be a JSON object");
        }
        Integer videoJob = jdbc.queryForObject(
            "SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND modality='text_to_video'",
            Integer.class, jobId, workerId);
        if (videoJob != null && videoJob > 0) {
            Integer artifactRecorded = jdbc.queryForObject(
                "SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND COALESCE(result,'{}'::jsonb) ->> 'artifact_path' IS NOT NULL",
                Integer.class, jobId, workerId);
            if (artifactRecorded == null || artifactRecorded == 0 || artifactStorage.resolve(jobId) == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A stored MP4 artifact is required before completing a video job");
            }
        }
        int n=jdbc.update("UPDATE compute_jobs SET status='SUCCEEDED',result=?::jsonb || COALESCE(result,'{}'::jsonb),completed_at=now() WHERE job_id=? AND worker_id=? AND status='RUNNING' AND (modality <> 'text_to_video' OR COALESCE(result,'{}'::jsonb) ->> 'artifact_path' IS NOT NULL)",
            json(result == null ? mapper.createObjectNode() : result),jobId,workerId);
        if(n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Job is not running on this worker");
        return Map.of("job_id",jobId.toString(),"status","SUCCEEDED");
    }

    @Transactional
    public Map<String,Object> fail(String workerId, UUID jobId, String error) {
        ensureWorker(workerId);
        int n=jdbc.update("UPDATE compute_jobs SET status='FAILED',error_message=?,completed_at=now() WHERE job_id=? AND worker_id=? AND status='RUNNING'",
            error,jobId,workerId);
        if(n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Job is not running on this worker");
        return Map.of("job_id",jobId.toString(),"status","FAILED");
    }

    public Map<String,Object> job(UUID id, UUID userId) {
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT job_id,modality,status,payload,result,error_message,created_at,claimed_at,completed_at FROM compute_jobs WHERE job_id=? AND user_id=?",id,userId);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Compute job not found");
        Map<String,Object> row = new LinkedHashMap<>(rows.get(0));
        Object result = row.get("result");
        if (result != null) {
            try {
                JsonNode resultNode = result instanceof Map<?,?>
                    ? mapper.valueToTree(result)
                    : mapper.readTree(result.toString());
                if (resultNode != null && resultNode.hasNonNull("artifact_path")) {
                    row.remove("result");
                    row.put("video_available", artifactStorage.resolve(id) != null);
                    row.put("video_url", "/api/v1/compute/jobs/" + id + "/video");
                }
            } catch (Exception ignored) { }
        }
        return row;
    }

    public Path downloadArtifact(UUID id, UUID userId) {
        Integer owned = jdbc.queryForObject("SELECT count(*) FROM compute_jobs WHERE job_id=? AND user_id=?", Integer.class, id, userId);
        if (owned == null || owned == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Compute job not found");
        Path path = artifactStorage.resolve(id);
        if (path == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Generated video is not available on this server. It may have expired after a restart.");
        return path;
    }

    private void ensureWorker(String id) {
        Integer n=jdbc.queryForObject("SELECT count(*) FROM compute_workers WHERE worker_id=? AND status='ONLINE' AND last_heartbeat_at > now() - interval '90 seconds'",Integer.class,id);
        if(n==null || n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Worker is offline; register or heartbeat first");
    }
    private JsonNode readJson(Object value) {
        if (value == null) return null;
        try {
            if (value instanceof JsonNode node) return node;
            if (value instanceof Map<?,?>) return mapper.valueToTree(value);
            return mapper.readTree(value.toString());
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Stored compute job JSON is invalid");
        }
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); } catch(Exception e) { throw new IllegalArgumentException("Cannot encode JSON",e); }
    }
} " +
            "THEN (hardware->>'gpu_vram_gib')::numeric >= 24 ELSE FALSE END)",
            Boolean.class, "Wan-AI/Wan2.2-TI2V-5B");
            Boolean.class, "Wan-AI/Wan2.2-TI2V-5B");
        return Map.of("platform","RIKSDO Compute Lab","online_workers",online,"queued_jobs",queued,"running_jobs",running,"workers",workers,"gpu_generation_ready",Boolean.TRUE.equals(gpuReady));
    }

    @Transactional
    public Map<String,Object> register(String id, String name, List<String> capabilities, JsonNode hardware) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{3,100}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid worker ID");
        String caps = json(capabilities == null ? List.of() : capabilities);
        String hw = json(hardware == null ? mapper.createObjectNode() : hardware);
        jdbc.update("""
            INSERT INTO compute_workers(worker_id,display_name,status,capabilities,hardware,last_heartbeat_at,updated_at)
            VALUES (?,?,'ONLINE',?::jsonb,?::jsonb,now(),now())
            ON CONFLICT(worker_id) DO UPDATE SET display_name=EXCLUDED.display_name,status='ONLINE',
            capabilities=EXCLUDED.capabilities,hardware=EXCLUDED.hardware,last_heartbeat_at=now(),updated_at=now()
            """, id,name,caps,hw);
        return Map.of("registered",true,"worker_id",id,"status","ONLINE","heartbeat_interval_seconds",30);
    }

    @Transactional
    public Map<String,Object> heartbeat(String id, JsonNode hardware) {
        int changed = jdbc.update("UPDATE compute_workers SET status='ONLINE',last_heartbeat_at=now(),updated_at=now(),hardware=COALESCE(?::jsonb,hardware) WHERE worker_id=?",
            hardware == null ? null : json(hardware),id);
        if (changed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Worker is not registered");
        return Map.of("worker_id",id,"status","ONLINE","server_time",Instant.now().toString());
    }

    @Transactional
    public Map<String,Object> submit(UUID userId, String modality, JsonNode payload) {
        if (!Set.of("text_to_video","image_to_video","vision","speech_to_text","text_to_speech","python").contains(modality))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Unsupported compute modality");
        if (payload == null || !payload.isObject()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Job payload must be a JSON object");
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO compute_jobs(job_id,user_id,modality,payload) VALUES (?, ?, ?, ?::jsonb)",id,userId,modality,json(payload));
        return Map.of("job_id",id.toString(),"status","QUEUED","modality",modality);
    }

    @Transactional
    public Map<String,Object> claim(String workerId, List<String> capabilities) {
        ensureWorker(workerId);
        List<String> supported = capabilities == null ? List.of() : capabilities.stream()
            .filter(v -> v != null && v.matches("[a-z_]{1,40}")).distinct().toList();
        if (supported.isEmpty()) { Map<String,Object> idle = new LinkedHashMap<>(); idle.put("job", null); idle.put("status", "IDLE"); return idle; }
        String placeholders = String.join(",", Collections.nCopies(supported.size(), "?"));
        String sql = "SELECT job_id,modality,payload FROM compute_jobs WHERE status='QUEUED' AND modality IN (" +
            placeholders + ") ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED";
        List<Map<String,Object>> rows=jdbc.queryForList(sql, supported.toArray());
        if(rows.isEmpty()) { Map<String,Object> idle = new LinkedHashMap<>(); idle.put("job", null); idle.put("status", "IDLE"); return idle; }
        Map<String,Object> row=rows.get(0);
        UUID id=(UUID)row.get("job_id");
        JsonNode payload = readJson(row.get("payload"));
        if (payload == null || !payload.isObject()) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Queued compute job has an invalid JSON payload");
        }
        jdbc.update("UPDATE compute_jobs SET status='RUNNING',worker_id=?,claimed_at=now() WHERE job_id=?",workerId,id);
        return Map.of("status","CLAIMED","job",Map.of("job_id",id.toString(),"modality",row.get("modality"),"payload",payload));
    }

    @Transactional
    public Map<String,Object> storeArtifact(String workerId, UUID jobId, InputStream mp4, long size) {
        ensureWorker(workerId);
        Integer owned = jdbc.queryForObject("SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND modality='text_to_video'", Integer.class, jobId, workerId);
        if (owned == null || owned == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Job is not running on this worker");
        try {
            Map<String,Object> artifact = artifactStorage.save(jobId, mp4, size);
            jdbc.update("UPDATE compute_jobs SET result=COALESCE(result,'{}'::jsonb) || ?::jsonb WHERE job_id=? AND worker_id=?",
                json(artifact), jobId, workerId);
            return artifact;
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store generated video.");
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
    }

    @Transactional
    public Map<String,Object> complete(String workerId, UUID jobId, JsonNode result) {
        ensureWorker(workerId);
        if (result != null && !result.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Job result must be a JSON object");
        }
        Integer videoJob = jdbc.queryForObject(
            "SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND modality='text_to_video'",
            Integer.class, jobId, workerId);
        if (videoJob != null && videoJob > 0) {
            Integer artifactRecorded = jdbc.queryForObject(
                "SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND COALESCE(result,'{}'::jsonb) ->> 'artifact_path' IS NOT NULL",
                Integer.class, jobId, workerId);
            if (artifactRecorded == null || artifactRecorded == 0 || artifactStorage.resolve(jobId) == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A stored MP4 artifact is required before completing a video job");
            }
        }
        int n=jdbc.update("UPDATE compute_jobs SET status='SUCCEEDED',result=?::jsonb || COALESCE(result,'{}'::jsonb),completed_at=now() WHERE job_id=? AND worker_id=? AND status='RUNNING' AND (modality <> 'text_to_video' OR COALESCE(result,'{}'::jsonb) ->> 'artifact_path' IS NOT NULL)",
            json(result == null ? mapper.createObjectNode() : result),jobId,workerId);
        if(n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Job is not running on this worker");
        return Map.of("job_id",jobId.toString(),"status","SUCCEEDED");
    }

    @Transactional
    public Map<String,Object> fail(String workerId, UUID jobId, String error) {
        ensureWorker(workerId);
        int n=jdbc.update("UPDATE compute_jobs SET status='FAILED',error_message=?,completed_at=now() WHERE job_id=? AND worker_id=? AND status='RUNNING'",
            error,jobId,workerId);
        if(n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Job is not running on this worker");
        return Map.of("job_id",jobId.toString(),"status","FAILED");
    }

    public Map<String,Object> job(UUID id, UUID userId) {
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT job_id,modality,status,payload,result,error_message,created_at,claimed_at,completed_at FROM compute_jobs WHERE job_id=? AND user_id=?",id,userId);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Compute job not found");
        Map<String,Object> row = new LinkedHashMap<>(rows.get(0));
        Object result = row.get("result");
        if (result != null) {
            try {
                JsonNode resultNode = result instanceof Map<?,?>
                    ? mapper.valueToTree(result)
                    : mapper.readTree(result.toString());
                if (resultNode != null && resultNode.hasNonNull("artifact_path")) {
                    row.remove("result");
                    row.put("video_available", artifactStorage.resolve(id) != null);
                    row.put("video_url", "/api/v1/compute/jobs/" + id + "/video");
                }
            } catch (Exception ignored) { }
        }
        return row;
    }

    public Path downloadArtifact(UUID id, UUID userId) {
        Integer owned = jdbc.queryForObject("SELECT count(*) FROM compute_jobs WHERE job_id=? AND user_id=?", Integer.class, id, userId);
        if (owned == null || owned == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Compute job not found");
        Path path = artifactStorage.resolve(id);
        if (path == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Generated video is not available on this server. It may have expired after a restart.");
        return path;
    }

    private void ensureWorker(String id) {
        Integer n=jdbc.queryForObject("SELECT count(*) FROM compute_workers WHERE worker_id=? AND status='ONLINE' AND last_heartbeat_at > now() - interval '90 seconds'",Integer.class,id);
        if(n==null || n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Worker is offline; register or heartbeat first");
    }
    private JsonNode readJson(Object value) {
        if (value == null) return null;
        try {
            if (value instanceof JsonNode node) return node;
            if (value instanceof Map<?,?>) return mapper.valueToTree(value);
            return mapper.readTree(value.toString());
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Stored compute job JSON is invalid");
        }
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); } catch(Exception e) { throw new IllegalArgumentException("Cannot encode JSON",e); }
    }
}
                  AND (hardware->>'gpu_vram_gib')::numeric >= 24
            )
            """, Boolean.class, "Wan-AI/Wan2.2-TI2V-5B");
        return Map.of("platform","RIKSDO Compute Lab","online_workers",online,"queued_jobs",queued,"running_jobs",running,"workers",workers,"gpu_generation_ready",Boolean.TRUE.equals(gpuReady));
    }

    @Transactional
    public Map<String,Object> register(String id, String name, List<String> capabilities, JsonNode hardware) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{3,100}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid worker ID");
        String caps = json(capabilities == null ? List.of() : capabilities);
        String hw = json(hardware == null ? mapper.createObjectNode() : hardware);
        jdbc.update("""
            INSERT INTO compute_workers(worker_id,display_name,status,capabilities,hardware,last_heartbeat_at,updated_at)
            VALUES (?,?,'ONLINE',?::jsonb,?::jsonb,now(),now())
            ON CONFLICT(worker_id) DO UPDATE SET display_name=EXCLUDED.display_name,status='ONLINE',
            capabilities=EXCLUDED.capabilities,hardware=EXCLUDED.hardware,last_heartbeat_at=now(),updated_at=now()
            """, id,name,caps,hw);
        return Map.of("registered",true,"worker_id",id,"status","ONLINE","heartbeat_interval_seconds",30);
    }

    @Transactional
    public Map<String,Object> heartbeat(String id, JsonNode hardware) {
        int changed = jdbc.update("UPDATE compute_workers SET status='ONLINE',last_heartbeat_at=now(),updated_at=now(),hardware=COALESCE(?::jsonb,hardware) WHERE worker_id=?",
            hardware == null ? null : json(hardware),id);
        if (changed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Worker is not registered");
        return Map.of("worker_id",id,"status","ONLINE","server_time",Instant.now().toString());
    }

    @Transactional
    public Map<String,Object> submit(UUID userId, String modality, JsonNode payload) {
        if (!Set.of("text_to_video","image_to_video","vision","speech_to_text","text_to_speech","python").contains(modality))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Unsupported compute modality");
        if (payload == null || !payload.isObject()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Job payload must be a JSON object");
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO compute_jobs(job_id,user_id,modality,payload) VALUES (?, ?, ?, ?::jsonb)",id,userId,modality,json(payload));
        return Map.of("job_id",id.toString(),"status","QUEUED","modality",modality);
    }

    @Transactional
    public Map<String,Object> claim(String workerId, List<String> capabilities) {
        ensureWorker(workerId);
        List<String> supported = capabilities == null ? List.of() : capabilities.stream()
            .filter(v -> v != null && v.matches("[a-z_]{1,40}")).distinct().toList();
        if (supported.isEmpty()) { Map<String,Object> idle = new LinkedHashMap<>(); idle.put("job", null); idle.put("status", "IDLE"); return idle; }
        String placeholders = String.join(",", Collections.nCopies(supported.size(), "?"));
        String sql = "SELECT job_id,modality,payload FROM compute_jobs WHERE status='QUEUED' AND modality IN (" +
            placeholders + ") ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED";
        List<Map<String,Object>> rows=jdbc.queryForList(sql, supported.toArray());
        if(rows.isEmpty()) { Map<String,Object> idle = new LinkedHashMap<>(); idle.put("job", null); idle.put("status", "IDLE"); return idle; }
        Map<String,Object> row=rows.get(0);
        UUID id=(UUID)row.get("job_id");
        JsonNode payload = readJson(row.get("payload"));
        if (payload == null || !payload.isObject()) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Queued compute job has an invalid JSON payload");
        }
        jdbc.update("UPDATE compute_jobs SET status='RUNNING',worker_id=?,claimed_at=now() WHERE job_id=?",workerId,id);
        return Map.of("status","CLAIMED","job",Map.of("job_id",id.toString(),"modality",row.get("modality"),"payload",payload));
    }

    @Transactional
    public Map<String,Object> storeArtifact(String workerId, UUID jobId, InputStream mp4, long size) {
        ensureWorker(workerId);
        Integer owned = jdbc.queryForObject("SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND modality='text_to_video'", Integer.class, jobId, workerId);
        if (owned == null || owned == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Job is not running on this worker");
        try {
            Map<String,Object> artifact = artifactStorage.save(jobId, mp4, size);
            jdbc.update("UPDATE compute_jobs SET result=COALESCE(result,'{}'::jsonb) || ?::jsonb WHERE job_id=? AND worker_id=?",
                json(artifact), jobId, workerId);
            return artifact;
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store generated video.");
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
    }

    @Transactional
    public Map<String,Object> complete(String workerId, UUID jobId, JsonNode result) {
        ensureWorker(workerId);
        if (result != null && !result.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Job result must be a JSON object");
        }
        Integer videoJob = jdbc.queryForObject(
            "SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND modality='text_to_video'",
            Integer.class, jobId, workerId);
        if (videoJob != null && videoJob > 0) {
            Integer artifactRecorded = jdbc.queryForObject(
                "SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND COALESCE(result,'{}'::jsonb) ->> 'artifact_path' IS NOT NULL",
                Integer.class, jobId, workerId);
            if (artifactRecorded == null || artifactRecorded == 0 || artifactStorage.resolve(jobId) == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A stored MP4 artifact is required before completing a video job");
            }
        }
        int n=jdbc.update("UPDATE compute_jobs SET status='SUCCEEDED',result=?::jsonb || COALESCE(result,'{}'::jsonb),completed_at=now() WHERE job_id=? AND worker_id=? AND status='RUNNING' AND (modality <> 'text_to_video' OR COALESCE(result,'{}'::jsonb) ->> 'artifact_path' IS NOT NULL)",
            json(result == null ? mapper.createObjectNode() : result),jobId,workerId);
        if(n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Job is not running on this worker");
        return Map.of("job_id",jobId.toString(),"status","SUCCEEDED");
    }

    @Transactional
    public Map<String,Object> fail(String workerId, UUID jobId, String error) {
        ensureWorker(workerId);
        int n=jdbc.update("UPDATE compute_jobs SET status='FAILED',error_message=?,completed_at=now() WHERE job_id=? AND worker_id=? AND status='RUNNING'",
            error,jobId,workerId);
        if(n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Job is not running on this worker");
        return Map.of("job_id",jobId.toString(),"status","FAILED");
    }

    public Map<String,Object> job(UUID id, UUID userId) {
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT job_id,modality,status,payload,result,error_message,created_at,claimed_at,completed_at FROM compute_jobs WHERE job_id=? AND user_id=?",id,userId);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Compute job not found");
        Map<String,Object> row = new LinkedHashMap<>(rows.get(0));
        Object result = row.get("result");
        if (result != null) {
            try {
                JsonNode resultNode = result instanceof Map<?,?>
                    ? mapper.valueToTree(result)
                    : mapper.readTree(result.toString());
                if (resultNode != null && resultNode.hasNonNull("artifact_path")) {
                    row.remove("result");
                    row.put("video_available", artifactStorage.resolve(id) != null);
                    row.put("video_url", "/api/v1/compute/jobs/" + id + "/video");
                }
            } catch (Exception ignored) { }
        }
        return row;
    }

    public Path downloadArtifact(UUID id, UUID userId) {
        Integer owned = jdbc.queryForObject("SELECT count(*) FROM compute_jobs WHERE job_id=? AND user_id=?", Integer.class, id, userId);
        if (owned == null || owned == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Compute job not found");
        Path path = artifactStorage.resolve(id);
        if (path == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Generated video is not available on this server. It may have expired after a restart.");
        return path;
    }

    private void ensureWorker(String id) {
        Integer n=jdbc.queryForObject("SELECT count(*) FROM compute_workers WHERE worker_id=? AND status='ONLINE' AND last_heartbeat_at > now() - interval '90 seconds'",Integer.class,id);
        if(n==null || n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Worker is offline; register or heartbeat first");
    }
    private JsonNode readJson(Object value) {
        if (value == null) return null;
        try {
            if (value instanceof JsonNode node) return node;
            if (value instanceof Map<?,?>) return mapper.valueToTree(value);
            return mapper.readTree(value.toString());
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Stored compute job JSON is invalid");
        }
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); } catch(Exception e) { throw new IllegalArgumentException("Cannot encode JSON",e); }
    }
} " +
            "THEN (hardware->>'gpu_vram_gib')::numeric >= 24 ELSE false END)",
            Boolean.class, "Wan-AI/Wan2.2-TI2V-5B");
        return Map.of("platform","RIKSDO Compute Lab","online_workers",online,"queued_jobs",queued,"running_jobs",running,"workers",workers,"gpu_generation_ready",Boolean.TRUE.equals(gpuReady));
    }

    @Transactional
    public Map<String,Object> register(String id, String name, List<String> capabilities, JsonNode hardware) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{3,100}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid worker ID");
        String caps = json(capabilities == null ? List.of() : capabilities);
        String hw = json(hardware == null ? mapper.createObjectNode() : hardware);
        jdbc.update("""
            INSERT INTO compute_workers(worker_id,display_name,status,capabilities,hardware,last_heartbeat_at,updated_at)
            VALUES (?,?,'ONLINE',?::jsonb,?::jsonb,now(),now())
            ON CONFLICT(worker_id) DO UPDATE SET display_name=EXCLUDED.display_name,status='ONLINE',
            capabilities=EXCLUDED.capabilities,hardware=EXCLUDED.hardware,last_heartbeat_at=now(),updated_at=now()
            """, id,name,caps,hw);
        return Map.of("registered",true,"worker_id",id,"status","ONLINE","heartbeat_interval_seconds",30);
    }

    @Transactional
    public Map<String,Object> heartbeat(String id, JsonNode hardware) {
        int changed = jdbc.update("UPDATE compute_workers SET status='ONLINE',last_heartbeat_at=now(),updated_at=now(),hardware=COALESCE(?::jsonb,hardware) WHERE worker_id=?",
            hardware == null ? null : json(hardware),id);
        if (changed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Worker is not registered");
        return Map.of("worker_id",id,"status","ONLINE","server_time",Instant.now().toString());
    }

    @Transactional
    public Map<String,Object> submit(UUID userId, String modality, JsonNode payload) {
        if (!Set.of("text_to_video","image_to_video","vision","speech_to_text","text_to_speech","python").contains(modality))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Unsupported compute modality");
        if (payload == null || !payload.isObject()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Job payload must be a JSON object");
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO compute_jobs(job_id,user_id,modality,payload) VALUES (?, ?, ?, ?::jsonb)",id,userId,modality,json(payload));
        return Map.of("job_id",id.toString(),"status","QUEUED","modality",modality);
    }

    @Transactional
    public Map<String,Object> claim(String workerId, List<String> capabilities) {
        ensureWorker(workerId);
        List<String> supported = capabilities == null ? List.of() : capabilities.stream()
            .filter(v -> v != null && v.matches("[a-z_]{1,40}")).distinct().toList();
        if (supported.isEmpty()) { Map<String,Object> idle = new LinkedHashMap<>(); idle.put("job", null); idle.put("status", "IDLE"); return idle; }
        String placeholders = String.join(",", Collections.nCopies(supported.size(), "?"));
        String sql = "SELECT job_id,modality,payload FROM compute_jobs WHERE status='QUEUED' AND modality IN (" +
            placeholders + ") ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED";
        List<Map<String,Object>> rows=jdbc.queryForList(sql, supported.toArray());
        if(rows.isEmpty()) { Map<String,Object> idle = new LinkedHashMap<>(); idle.put("job", null); idle.put("status", "IDLE"); return idle; }
        Map<String,Object> row=rows.get(0);
        UUID id=(UUID)row.get("job_id");
        JsonNode payload = readJson(row.get("payload"));
        if (payload == null || !payload.isObject()) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Queued compute job has an invalid JSON payload");
        }
        jdbc.update("UPDATE compute_jobs SET status='RUNNING',worker_id=?,claimed_at=now() WHERE job_id=?",workerId,id);
        return Map.of("status","CLAIMED","job",Map.of("job_id",id.toString(),"modality",row.get("modality"),"payload",payload));
    }

    @Transactional
    public Map<String,Object> storeArtifact(String workerId, UUID jobId, InputStream mp4, long size) {
        ensureWorker(workerId);
        Integer owned = jdbc.queryForObject("SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND modality='text_to_video'", Integer.class, jobId, workerId);
        if (owned == null || owned == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Job is not running on this worker");
        try {
            Map<String,Object> artifact = artifactStorage.save(jobId, mp4, size);
            jdbc.update("UPDATE compute_jobs SET result=COALESCE(result,'{}'::jsonb) || ?::jsonb WHERE job_id=? AND worker_id=?",
                json(artifact), jobId, workerId);
            return artifact;
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store generated video.");
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
    }

    @Transactional
    public Map<String,Object> complete(String workerId, UUID jobId, JsonNode result) {
        ensureWorker(workerId);
        if (result != null && !result.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Job result must be a JSON object");
        }
        Integer videoJob = jdbc.queryForObject(
            "SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND modality='text_to_video'",
            Integer.class, jobId, workerId);
        if (videoJob != null && videoJob > 0) {
            Integer artifactRecorded = jdbc.queryForObject(
                "SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND COALESCE(result,'{}'::jsonb) ->> 'artifact_path' IS NOT NULL",
                Integer.class, jobId, workerId);
            if (artifactRecorded == null || artifactRecorded == 0 || artifactStorage.resolve(jobId) == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A stored MP4 artifact is required before completing a video job");
            }
        }
        int n=jdbc.update("UPDATE compute_jobs SET status='SUCCEEDED',result=?::jsonb || COALESCE(result,'{}'::jsonb),completed_at=now() WHERE job_id=? AND worker_id=? AND status='RUNNING' AND (modality <> 'text_to_video' OR COALESCE(result,'{}'::jsonb) ->> 'artifact_path' IS NOT NULL)",
            json(result == null ? mapper.createObjectNode() : result),jobId,workerId);
        if(n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Job is not running on this worker");
        return Map.of("job_id",jobId.toString(),"status","SUCCEEDED");
    }

    @Transactional
    public Map<String,Object> fail(String workerId, UUID jobId, String error) {
        ensureWorker(workerId);
        int n=jdbc.update("UPDATE compute_jobs SET status='FAILED',error_message=?,completed_at=now() WHERE job_id=? AND worker_id=? AND status='RUNNING'",
            error,jobId,workerId);
        if(n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Job is not running on this worker");
        return Map.of("job_id",jobId.toString(),"status","FAILED");
    }

    public Map<String,Object> job(UUID id, UUID userId) {
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT job_id,modality,status,payload,result,error_message,created_at,claimed_at,completed_at FROM compute_jobs WHERE job_id=? AND user_id=?",id,userId);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Compute job not found");
        Map<String,Object> row = new LinkedHashMap<>(rows.get(0));
        Object result = row.get("result");
        if (result != null) {
            try {
                JsonNode resultNode = result instanceof Map<?,?>
                    ? mapper.valueToTree(result)
                    : mapper.readTree(result.toString());
                if (resultNode != null && resultNode.hasNonNull("artifact_path")) {
                    row.remove("result");
                    row.put("video_available", artifactStorage.resolve(id) != null);
                    row.put("video_url", "/api/v1/compute/jobs/" + id + "/video");
                }
            } catch (Exception ignored) { }
        }
        return row;
    }

    public Path downloadArtifact(UUID id, UUID userId) {
        Integer owned = jdbc.queryForObject("SELECT count(*) FROM compute_jobs WHERE job_id=? AND user_id=?", Integer.class, id, userId);
        if (owned == null || owned == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Compute job not found");
        Path path = artifactStorage.resolve(id);
        if (path == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Generated video is not available on this server. It may have expired after a restart.");
        return path;
    }

    private void ensureWorker(String id) {
        Integer n=jdbc.queryForObject("SELECT count(*) FROM compute_workers WHERE worker_id=? AND status='ONLINE' AND last_heartbeat_at > now() - interval '90 seconds'",Integer.class,id);
        if(n==null || n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Worker is offline; register or heartbeat first");
    }
    private JsonNode readJson(Object value) {
        if (value == null) return null;
        try {
            if (value instanceof JsonNode node) return node;
            if (value instanceof Map<?,?>) return mapper.valueToTree(value);
            return mapper.readTree(value.toString());
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Stored compute job JSON is invalid");
        }
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); } catch(Exception e) { throw new IllegalArgumentException("Cannot encode JSON",e); }
    }
}
                  AND (hardware->>'gpu_vram_gib')::numeric >= 24
            )
            """, Boolean.class, "Wan-AI/Wan2.2-TI2V-5B");
        return Map.of("platform","RIKSDO Compute Lab","online_workers",online,"queued_jobs",queued,"running_jobs",running,"workers",workers,"gpu_generation_ready",Boolean.TRUE.equals(gpuReady));
    }

    @Transactional
    public Map<String,Object> register(String id, String name, List<String> capabilities, JsonNode hardware) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{3,100}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid worker ID");
        String caps = json(capabilities == null ? List.of() : capabilities);
        String hw = json(hardware == null ? mapper.createObjectNode() : hardware);
        jdbc.update("""
            INSERT INTO compute_workers(worker_id,display_name,status,capabilities,hardware,last_heartbeat_at,updated_at)
            VALUES (?,?,'ONLINE',?::jsonb,?::jsonb,now(),now())
            ON CONFLICT(worker_id) DO UPDATE SET display_name=EXCLUDED.display_name,status='ONLINE',
            capabilities=EXCLUDED.capabilities,hardware=EXCLUDED.hardware,last_heartbeat_at=now(),updated_at=now()
            """, id,name,caps,hw);
        return Map.of("registered",true,"worker_id",id,"status","ONLINE","heartbeat_interval_seconds",30);
    }

    @Transactional
    public Map<String,Object> heartbeat(String id, JsonNode hardware) {
        int changed = jdbc.update("UPDATE compute_workers SET status='ONLINE',last_heartbeat_at=now(),updated_at=now(),hardware=COALESCE(?::jsonb,hardware) WHERE worker_id=?",
            hardware == null ? null : json(hardware),id);
        if (changed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Worker is not registered");
        return Map.of("worker_id",id,"status","ONLINE","server_time",Instant.now().toString());
    }

    @Transactional
    public Map<String,Object> submit(UUID userId, String modality, JsonNode payload) {
        if (!Set.of("text_to_video","image_to_video","vision","speech_to_text","text_to_speech","python").contains(modality))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Unsupported compute modality");
        if (payload == null || !payload.isObject()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Job payload must be a JSON object");
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO compute_jobs(job_id,user_id,modality,payload) VALUES (?, ?, ?, ?::jsonb)",id,userId,modality,json(payload));
        return Map.of("job_id",id.toString(),"status","QUEUED","modality",modality);
    }

    @Transactional
    public Map<String,Object> claim(String workerId, List<String> capabilities) {
        ensureWorker(workerId);
        List<String> supported = capabilities == null ? List.of() : capabilities.stream()
            .filter(v -> v != null && v.matches("[a-z_]{1,40}")).distinct().toList();
        if (supported.isEmpty()) { Map<String,Object> idle = new LinkedHashMap<>(); idle.put("job", null); idle.put("status", "IDLE"); return idle; }
        String placeholders = String.join(",", Collections.nCopies(supported.size(), "?"));
        String sql = "SELECT job_id,modality,payload FROM compute_jobs WHERE status='QUEUED' AND modality IN (" +
            placeholders + ") ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED";
        List<Map<String,Object>> rows=jdbc.queryForList(sql, supported.toArray());
        if(rows.isEmpty()) { Map<String,Object> idle = new LinkedHashMap<>(); idle.put("job", null); idle.put("status", "IDLE"); return idle; }
        Map<String,Object> row=rows.get(0);
        UUID id=(UUID)row.get("job_id");
        JsonNode payload = readJson(row.get("payload"));
        if (payload == null || !payload.isObject()) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Queued compute job has an invalid JSON payload");
        }
        jdbc.update("UPDATE compute_jobs SET status='RUNNING',worker_id=?,claimed_at=now() WHERE job_id=?",workerId,id);
        return Map.of("status","CLAIMED","job",Map.of("job_id",id.toString(),"modality",row.get("modality"),"payload",payload));
    }

    @Transactional
    public Map<String,Object> storeArtifact(String workerId, UUID jobId, InputStream mp4, long size) {
        ensureWorker(workerId);
        Integer owned = jdbc.queryForObject("SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND modality='text_to_video'", Integer.class, jobId, workerId);
        if (owned == null || owned == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Job is not running on this worker");
        try {
            Map<String,Object> artifact = artifactStorage.save(jobId, mp4, size);
            jdbc.update("UPDATE compute_jobs SET result=COALESCE(result,'{}'::jsonb) || ?::jsonb WHERE job_id=? AND worker_id=?",
                json(artifact), jobId, workerId);
            return artifact;
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store generated video.");
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
    }

    @Transactional
    public Map<String,Object> complete(String workerId, UUID jobId, JsonNode result) {
        ensureWorker(workerId);
        if (result != null && !result.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Job result must be a JSON object");
        }
        Integer videoJob = jdbc.queryForObject(
            "SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND modality='text_to_video'",
            Integer.class, jobId, workerId);
        if (videoJob != null && videoJob > 0) {
            Integer artifactRecorded = jdbc.queryForObject(
                "SELECT count(*) FROM compute_jobs WHERE job_id=? AND worker_id=? AND status='RUNNING' AND COALESCE(result,'{}'::jsonb) ->> 'artifact_path' IS NOT NULL",
                Integer.class, jobId, workerId);
            if (artifactRecorded == null || artifactRecorded == 0 || artifactStorage.resolve(jobId) == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A stored MP4 artifact is required before completing a video job");
            }
        }
        int n=jdbc.update("UPDATE compute_jobs SET status='SUCCEEDED',result=?::jsonb || COALESCE(result,'{}'::jsonb),completed_at=now() WHERE job_id=? AND worker_id=? AND status='RUNNING' AND (modality <> 'text_to_video' OR COALESCE(result,'{}'::jsonb) ->> 'artifact_path' IS NOT NULL)",
            json(result == null ? mapper.createObjectNode() : result),jobId,workerId);
        if(n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Job is not running on this worker");
        return Map.of("job_id",jobId.toString(),"status","SUCCEEDED");
    }

    @Transactional
    public Map<String,Object> fail(String workerId, UUID jobId, String error) {
        ensureWorker(workerId);
        int n=jdbc.update("UPDATE compute_jobs SET status='FAILED',error_message=?,completed_at=now() WHERE job_id=? AND worker_id=? AND status='RUNNING'",
            error,jobId,workerId);
        if(n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Job is not running on this worker");
        return Map.of("job_id",jobId.toString(),"status","FAILED");
    }

    public Map<String,Object> job(UUID id, UUID userId) {
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT job_id,modality,status,payload,result,error_message,created_at,claimed_at,completed_at FROM compute_jobs WHERE job_id=? AND user_id=?",id,userId);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Compute job not found");
        Map<String,Object> row = new LinkedHashMap<>(rows.get(0));
        Object result = row.get("result");
        if (result != null) {
            try {
                JsonNode resultNode = result instanceof Map<?,?>
                    ? mapper.valueToTree(result)
                    : mapper.readTree(result.toString());
                if (resultNode != null && resultNode.hasNonNull("artifact_path")) {
                    row.remove("result");
                    row.put("video_available", artifactStorage.resolve(id) != null);
                    row.put("video_url", "/api/v1/compute/jobs/" + id + "/video");
                }
            } catch (Exception ignored) { }
        }
        return row;
    }

    public Path downloadArtifact(UUID id, UUID userId) {
        Integer owned = jdbc.queryForObject("SELECT count(*) FROM compute_jobs WHERE job_id=? AND user_id=?", Integer.class, id, userId);
        if (owned == null || owned == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Compute job not found");
        Path path = artifactStorage.resolve(id);
        if (path == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Generated video is not available on this server. It may have expired after a restart.");
        return path;
    }

    private void ensureWorker(String id) {
        Integer n=jdbc.queryForObject("SELECT count(*) FROM compute_workers WHERE worker_id=? AND status='ONLINE' AND last_heartbeat_at > now() - interval '90 seconds'",Integer.class,id);
        if(n==null || n==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"Worker is offline; register or heartbeat first");
    }
    private JsonNode readJson(Object value) {
        if (value == null) return null;
        try {
            if (value instanceof JsonNode node) return node;
            if (value instanceof Map<?,?>) return mapper.valueToTree(value);
            return mapper.readTree(value.toString());
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Stored compute job JSON is invalid");
        }
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); } catch(Exception e) { throw new IllegalArgumentException("Cannot encode JSON",e); }
    }
}