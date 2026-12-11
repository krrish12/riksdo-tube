package com.riksdo.backend.compute;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

@Service
public class ComputeArtifactStorage {
    private final String bucket;
    private final S3Client client;
    private final S3Presigner presigner;

    public ComputeArtifactStorage(
            @Value("${RIKSDO_S3_BUCKET:}") String bucket,
            @Value("${RIKSDO_S3_REGION:auto}") String region,
            @Value("${RIKSDO_S3_ENDPOINT:}") String endpoint,
            @Value("${RIKSDO_S3_ACCESS_KEY:}") String accessKey,
            @Value("${RIKSDO_S3_SECRET_KEY:}") String secretKey) {
        this.bucket = bucket;
        if (bucket.isBlank() || accessKey.isBlank() || secretKey.isBlank()) {
            client = null; presigner = null;
        } else {
            var credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey));
            var builder = S3Client.builder().region(Region.of(region)).credentialsProvider(credentials);
            var signerBuilder = S3Presigner.builder().region(Region.of(region)).credentialsProvider(credentials);
            if (!endpoint.isBlank()) {
                builder.endpointOverride(URI.create(endpoint));
                signerBuilder.endpointOverride(URI.create(endpoint));
            }
            client = builder.build(); presigner = signerBuilder.build();
        }
    }

    public boolean configured() { return client != null; }

    public Map<String,Object> save(UUID jobId, byte[] bytes) {
        if (!configured()) throw new IllegalStateException("Video storage is not configured. Set RIKSDO_S3_BUCKET, RIKSDO_S3_ACCESS_KEY and RIKSDO_S3_SECRET_KEY.");
        if (bytes == null || bytes.length < 100) throw new IllegalArgumentException("Uploaded MP4 is empty or too small.");
        String key = "riksdo/videos/" + jobId + ".mp4";
        client.putObject(PutObjectRequest.builder().bucket(bucket).key(key).contentType("video/mp4").contentLength((long) bytes.length).build(), RequestBody.fromBytes(bytes));
        return Map.of("artifact_key", key, "size_bytes", bytes.length, "content_type", "video/mp4");
    }

    public String downloadUrl(String key) {
        if (!configured() || key == null || !key.startsWith("riksdo/videos/")) return null;
        var request = GetObjectRequest.builder().bucket(bucket).key(key).build();
        var presign = GetObjectPresignRequest.builder().signatureDuration(Duration.ofMinutes(30)).getObjectRequest(request).build();
        return presigner.presignGetObject(presign).url().toString();
    }
}
