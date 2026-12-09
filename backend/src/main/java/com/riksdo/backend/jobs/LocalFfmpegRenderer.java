package com.riksdo.backend.jobs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.Locale;

@Component
public class LocalFfmpegRenderer {
    private static final Logger log = LoggerFactory.getLogger(LocalFfmpegRenderer.class);
    // Keep CPU and peak memory predictable on small container instances.
    private static final int WIDTH = 640;
    private static final int HEIGHT = 360;
    private static final int FPS = 15;
    private final String ffmpegPath;
    private final Path outputDir;
    @Value("${riksdo.renderer.tts-path:espeak-ng}")
    private String ttsPath = "espeak-ng";

    public LocalFfmpegRenderer(
            @Value("${riksdo.renderer.ffmpeg-path:ffmpeg}") String ffmpegPath,
            @Value("${riksdo.renderer.output-dir:/tmp/riksdo-generated}") String outputDir) {
        this.ffmpegPath = ffmpegPath;
        this.outputDir = Paths.get(outputDir).toAbsolutePath().normalize();
    }

    /**
     * Serialize FFmpeg renders: multiple simultaneous encoders can exceed the
     * memory limit of small Render instances.
     */
    public synchronized Path render(UUID jobId, String prompt, String language)
            throws IOException, InterruptedException {
        return render(jobId, prompt, language, 15);
    }

    public synchronized Path render(UUID jobId, String prompt, String language, int durationSeconds)
            throws IOException, InterruptedException {
        if (durationSeconds < 5 || durationSeconds > 60 || durationSeconds % 5 != 0) {
            throw new IllegalArgumentException("durationSeconds must be 5 to 60 in 5-second increments");
        }
        Files.createDirectories(outputDir);
        Path work = Files.createTempDirectory(outputDir, jobId + "-");
        try {
            Path concat = work.resolve("concat.txt");
            String[] cards = {
                "RIKSDO TUBE | " + language + "\n" + wrap(prompt, 32, 3),
                "THE STORY\nA cinematic sequence\nSmooth visual transitions",
                "CREATED WITH RIKSDO TUBE\nYour idea. Your story."
            };
            StringBuilder manifest = new StringBuilder();
            for (int i = 0; i < cards.length; i++) {
                log.info("Rendering low-memory video scene {}/3; jobId={}, size={}x{}@{}fps",
                        i + 1, jobId, WIDTH, HEIGHT, FPS);
                Path textFile = work.resolve("scene-" + i + ".txt");
                Files.writeString(textFile, cards[i], StandardCharsets.UTF_8);
                Path segment = work.resolve("scene-" + i + ".mp4");
                String filter = "drawtext=fontfile=/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf:"
                        + "textfile=" + textFile + ":fontcolor=white:fontsize=26:"
                        + "line_spacing=12:x=(w-text_w)/2:y=(h-text_h)/2:"
                        + "box=1:boxcolor=black@0.38:boxborderw=18,"
                        + "zoompan=z='min(zoom+0.0005,1.05)':x='iw/2-(iw/zoom/2)':y='ih/2-(ih/zoom/2)':d=1:s="
                        + WIDTH + "x" + HEIGHT + ":fps=" + FPS
                        + ",fade=t=in:st=0:d=0.35,fade=t=out:st=" + Math.max(0.35, durationSeconds / 3.0 - 0.35) + ":d=0.35";
                run(List.of(ffmpegPath, "-y", "-filter_threads", "1", "-threads", "1",
                        "-f", "lavfi", "-i",
                        "color=c=" + (i == 0 ? "0x17162C" : i == 1 ? "0x123047" : "0x20203A")
                                + ":s=" + WIDTH + "x" + HEIGHT + ":r=" + FPS + ":d=" + (durationSeconds / 3.0),
                        "-vf", filter, "-c:v", "libx264", "-preset", "ultrafast", "-crf", "30",
                        "-threads", "1", "-pix_fmt", "yuv420p", "-an",
                        "-movflags", "+faststart", segment.toString()),
                        work, jobId, "scene " + (i + 1));
                manifest.append("file '").append(segment.toString().replace("'", "'\\''")).append("'\n");
            }
            Files.writeString(concat, manifest, StandardCharsets.UTF_8);
            Path silentVideo = work.resolve("silent-video.mp4");
            log.info("Concatenating rendered scenes; jobId={}", jobId);
            run(List.of(ffmpegPath, "-y", "-threads", "1", "-f", "concat", "-safe", "0",
                    "-i", concat.toString(), "-c", "copy", "-movflags", "+faststart", silentVideo.toString()),
                    work, jobId, "scene concat");

            // Offline speech synthesis: no cloud service, account, or API key is used.
            Path narration = work.resolve("narration.wav");
            String speech = narrationText(prompt);
            String voice = voiceFor(language);
            try {
                runTts(List.of(ttsPath, "-v", voice, "-s", "170", "-p", "48", "-a", "165",
                        "-w", narration.toString(), speech), work, jobId);
            } catch (IOException voiceError) {
                if ("en-us".equals(voice)) throw voiceError;
                log.warn("Offline voice '{}' unavailable; retrying narration in English. jobId={}", voice, jobId);
                runTts(List.of(ttsPath, "-v", "en-us", "-s", "170", "-p", "48", "-a", "165",
                        "-w", narration.toString(), speech), work, jobId);
            }

            Path result = outputDir.resolve(jobId + ".mp4");
            log.info("Muxing offline narration into final MP4; jobId={}", jobId);
            run(List.of(ffmpegPath, "-y", "-threads", "1", "-i", silentVideo.toString(),
                    "-i", narration.toString(), "-map", "0:v:0", "-map", "1:a:0",
                    "-c:v", "copy", "-c:a", "aac", "-b:a", "96k", "-af", "apad",
                    "-t", Integer.toString(durationSeconds), "-movflags", "+faststart", result.toString()),
                    work, jobId, "narration mux");
            log.info("Final narrated MP4 created; jobId={}, path={}, sizeBytes={}", jobId, result, Files.size(result));
            return result;
        } finally {
            deleteTree(work);
        }
    }

    private String narrationText(String prompt) {
        String clean = prompt.replaceAll("[\\r\\n]+", " ").replaceAll("\\s+", " ").trim();
        if (clean.length() > 150) clean = clean.substring(0, 147).replaceAll("\\s+\\S*$", "") + "...";
        return "Here is your story. " + clean;
    }

    private String voiceFor(String language) {
        String normalized = language == null ? "" : language.toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "hindi", "हिन्दी" -> "hi";
            case "telugu", "తెలుగు" -> "te";
            case "tamil", "தமிழ்" -> "ta";
            case "kannada", "ಕನ್ನಡ" -> "kn";
            case "malayalam", "മലയാളം" -> "ml";
            case "bengali", "বাংলা" -> "bn";
            case "marathi", "मराठी" -> "mr";
            case "gujarati", "ગુજરાતી" -> "gu";
            case "punjabi", "ਪੰਜਾਬੀ" -> "pa";
            case "urdu", "اردو" -> "ur";
            default -> "en-us";
        };
    }

    private void runTts(List<String> command, Path directory, UUID jobId)
            throws IOException, InterruptedException {
        Path logFile = directory.resolve("tts.log");
        log.info("Starting offline speech synthesis; jobId={}", jobId);
        Process process = new ProcessBuilder(command).directory(directory.toFile())
                .redirectErrorStream(true).redirectOutput(logFile.toFile()).start();
        if (!process.waitFor(45, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IOException("Offline speech synthesis timed out");
        }
        if (process.exitValue() != 0 || !Files.isRegularFile(directory.resolve("narration.wav"))) {
            String output = Files.exists(logFile) ? Files.readString(logFile) : "No speech engine output";
            throw new IOException("Offline speech synthesis failed: "
                    + output.substring(0, Math.min(output.length(), 800)));
        }
        log.info("Offline speech synthesis completed; jobId={}", jobId);
    }

    private void run(List<String> command, Path directory, UUID jobId, String step)
            throws IOException, InterruptedException {
        Path logFile = directory.resolve("ffmpeg-" + step.replace(' ', '-') + ".log");
        log.info("Starting FFmpeg step '{}'; jobId={}", step, jobId);
        Process process = new ProcessBuilder(command).directory(directory.toFile())
                .redirectErrorStream(true).redirectOutput(logFile.toFile()).start();
        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IOException("FFmpeg timed out after 120 seconds during " + step);
        }
        if (process.exitValue() != 0) {
            String output = Files.exists(logFile) ? Files.readString(logFile) : "No FFmpeg output";
            String detail = output.substring(0, Math.min(output.length(), 1200));
            throw new IOException("FFmpeg failed during " + step + " (exit "
                    + process.exitValue() + "): " + detail);
        }
        log.info("FFmpeg step '{}' finished; jobId={}", step, jobId);
    }

    private String wrap(String value, int width, int maxLines) {
        String[] words = value.replaceAll("[\\r\\n]+", " ").split("\\s+");
        StringBuilder out = new StringBuilder();
        StringBuilder line = new StringBuilder();
        int lines = 1;
        for (String word : words) {
            if (line.length() + word.length() + 1 > width && line.length() > 0) {
                out.append(line).append("\n");
                line.setLength(0);
                if (++lines > maxLines) break;
            }
            if (line.length() > 0) line.append(' ');
            line.append(word);
        }
        if (lines <= maxLines && line.length() > 0) out.append(line);
        return out.toString().replace("'", "").replace(":", " ");
    }

    private void deleteTree(Path root) {
        try (var paths = Files.walk(root)) {
            paths.sorted((a, b) -> b.compareTo(a)).forEach(path -> {
                try { Files.deleteIfExists(path); } catch (IOException ignored) { }
            });
        } catch (IOException ignored) { }
    }
}
