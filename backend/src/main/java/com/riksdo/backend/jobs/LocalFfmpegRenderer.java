package com.riksdo.backend.jobs;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
public class LocalFfmpegRenderer {
    private final String ffmpegPath;
    private final Path outputDir;

    public LocalFfmpegRenderer(
            @Value("${riksdo.renderer.ffmpeg-path:ffmpeg}") String ffmpegPath,
            @Value("${riksdo.renderer.output-dir:/tmp/riksdo-generated}") String outputDir) {
        this.ffmpegPath = ffmpegPath;
        this.outputDir = Paths.get(outputDir).toAbsolutePath().normalize();
    }

    public Path render(UUID jobId, String prompt, String language) throws IOException, InterruptedException {
        Files.createDirectories(outputDir);
        Path work = Files.createTempDirectory(outputDir, jobId + "-");
        Path concat = work.resolve("concat.txt");
        String[] cards = {
            "RIKSDO TUBE | " + language + "\n" + wrap(prompt, 42, 3),
            "THE STORY\nA cinematic sequence\nSmooth visual transitions",
            "CREATED WITH RIKSDO TUBE\nYour idea. Your story."
        };
        StringBuilder manifest = new StringBuilder();
        for (int i = 0; i < cards.length; i++) {
            Path textFile = work.resolve("scene-" + i + ".txt");
            Files.writeString(textFile, cards[i], StandardCharsets.UTF_8);
            Path segment = work.resolve("scene-" + i + ".mp4");
            String filter = "drawtext=fontfile=/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf:"
                    + "textfile=" + textFile + ":fontcolor=white:fontsize=42:"
                    + "line_spacing=18:x=(w-text_w)/2:y=(h-text_h)/2:"
                    + "box=1:boxcolor=black@0.38:boxborderw=28,"
                    + "zoompan=z='min(zoom+0.0005,1.05)':x='iw/2-(iw/zoom/2)':y='ih/2-(ih/zoom/2)':d=1:s=1280x720:fps=24,"
                    + "fade=t=in:st=0:d=0.35,fade=t=out:st=4.65:d=0.35";
            run(List.of(ffmpegPath, "-y", "-f", "lavfi", "-i",
                    "color=c=" + (i == 0 ? "0x17162C" : i == 1 ? "0x123047" : "0x20203A") + ":s=1280x720:r=24:d=5",
                    "-vf", filter, "-c:v", "libx264", "-pix_fmt", "yuv420p", "-an",
                    "-movflags", "+faststart", segment.toString()), work);
            manifest.append("file '").append(segment.toString().replace("'", "'\\''")).append("'\n");
        }
        Files.writeString(concat, manifest, StandardCharsets.UTF_8);
        Path result = outputDir.resolve(jobId + ".mp4");
        run(List.of(ffmpegPath, "-y", "-f", "concat", "-safe", "0", "-i", concat.toString(),
                "-c", "copy", "-movflags", "+faststart", result.toString()), work);
        deleteTree(work);
        return result;
    }

    private void run(List<String> command, Path directory) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).directory(directory.toFile())
                .redirectErrorStream(true).redirectOutput(directory.resolve("ffmpeg.log").toFile()).start();
        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IOException("FFmpeg timed out after 120 seconds");
        }
        if (process.exitValue() != 0) {
            String log = Files.exists(directory.resolve("ffmpeg.log"))
                    ? Files.readString(directory.resolve("ffmpeg.log")) : "No FFmpeg output";
            throw new IOException("FFmpeg failed: " + log.substring(0, Math.min(log.length(), 900)));
        }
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
