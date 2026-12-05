package io.beanvortex.bitkip.utils;

import javafx.application.Platform;
import org.controlsfx.control.Notifications;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static io.beanvortex.bitkip.config.AppConfigs.log;

public final class FileOpener {

    private enum OS { WINDOWS, MAC, LINUX, OTHER }

    private static final OS CURRENT_OS = detectOs();

    private static OS detectOs() {
        var os = System.getProperty("os.name", "").toLowerCase();
        if (os.contains("win")) return OS.WINDOWS;
        if (os.contains("mac") || os.contains("darwin")) return OS.MAC;
        if (os.contains("nux") || os.contains("nix") || os.contains("bsd")) return OS.LINUX;
        return OS.OTHER;
    }

    public static CompletableFuture<Void> open(File file) {
        if (!file.exists()) {
             Notifications.create()
                    .title("File not found")
                    .text("%s has been moved or removed".formatted(file.getName()))
                    .showError();
            log.error("File does not exists : {}", file.getAbsolutePath());
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.runAsync(() -> {
            try {
                openBlocking(file.getAbsoluteFile());
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        });
    }

    private static void openBlocking(File file) throws IOException {
        if (!file.exists())
            throw new IOException("File does not exist: " + file);

        var path = file.getPath();
        List<List<String>> candidates = switch (CURRENT_OS) {
            case WINDOWS -> List.of(
                    List.of("rundll32", "url.dll,FileProtocolHandler", path),
                    List.of("explorer.exe", path));
            case MAC -> List.of(
                    List.of("open", path));
            case LINUX -> linuxCandidates(file);
            case OTHER -> throw new IOException("Unsupported OS: " + System.getProperty("os.name"));
        };

        IOException last = null;
        for (var cmd : candidates) {
            try {
                if (run(cmd, file.getParentFile()))
                    return;
            } catch (IOException e) {
                last = e;
            }
        }
        throw new IOException("No handler could open " + file, last);
    }

    private static List<List<String>> linuxCandidates(File file) {
        var path = file.getPath();
        var name = file.getName().toLowerCase();
        // Executables are run, not "opened"
        if (name.endsWith(".appimage") || name.endsWith(".run") || name.endsWith(".sh")) {
            file.setExecutable(true, true);
            return List.of(List.of(path));
        }
        return List.of(
                List.of("xdg-open", path),
                List.of("gio", "open", path),
                List.of("kde-open5", path),
                List.of("kde-open", path),
                List.of("exo-open", path),
                List.of("gnome-open", path));
    }

    /** Returns true if the launcher reported success (or is still running). */
    private static boolean run(List<String> cmd, File workDir) throws IOException {
        var process = new ProcessBuilder(cmd)
                .directory(workDir)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        try {
            // Launchers normally return quickly; if one keeps running, assume it worked
            if (!process.waitFor(5, TimeUnit.SECONDS)) return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return true;
        }
        int code = process.exitValue();
        // explorer.exe always exits with 1, even on success
        return code == 0 || cmd.get(0).equals("explorer.exe");
    }
}