package com.habitrain.lottery.storage;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.record.LocalMatchRecordStore;
import com.habitrain.lottery.title.LocalTitleStore;
import net.minecraft.server.MinecraftServer;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystemException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class LotteryBackupService {
    public static final int MAX_RETAINED_BACKUPS = 5;

    private static final DateTimeFormatter TS =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final Pattern BACKUP_ZIP_NAME =
            Pattern.compile("^\\d{8}-\\d{6}(?:-\\d+)?\\.zip$");
    private static final long IN_MEMORY_READ_LIMIT = 4L * 1024L * 1024L;
    private static final int FILE_READ_RETRIES = 3;
    private static final long FILE_READ_RETRY_BACKOFF_MS = 15L;

    private static final AtomicBoolean BACKUP_RUNNING = new AtomicBoolean(false);
    private static final Object EXECUTOR_LOCK = new Object();
    private static ExecutorService executor;
    private static boolean shuttingDown;

    private LotteryBackupService() {
    }

    public record Result(boolean ok, String message, Path snapshotDir) {
        public static Result fail(String message) {
            return new Result(false, message, null);
        }

        public static Result ok(String message, Path archiveOrDir) {
            return new Result(true, message, archiveOrDir);
        }
    }

    public enum StartStatus {
        STARTED,
        ALREADY_RUNNING,
        FAILED
    }

    public record StartResult(StartStatus status, String message) {
        public static StartResult started() {
            return new StartResult(StartStatus.STARTED, "后台备份已开始");
        }

        public static StartResult alreadyRunning() {
            return new StartResult(StartStatus.ALREADY_RUNNING, "已有备份正在进行中，请稍候");
        }

        public static StartResult failed(String message) {
            return new StartResult(StartStatus.FAILED, message);
        }
    }

    public static boolean isRunning() {
        return BACKUP_RUNNING.get();
    }

    /**
     * Flush dirty player/title stores briefly on the server thread, then archive
     * {@code world/habitrain_lottery} into {@code <backupRoot>/<ts>.zip} on a background
     * daemon thread and prune older archives beyond {@link #MAX_RETAINED_BACKUPS}.
     */
    public static StartResult startAsyncBackup(MinecraftServer server, Consumer<Result> onComplete) {
        if (!WorldLotteryPaths.ready()) {
            return StartResult.failed("备份失败: 世界未加载");
        }
        Path source = WorldLotteryPaths.root();
        if (source == null || !Files.isDirectory(source)) {
            return StartResult.failed("备份失败: habitrain_lottery 不存在");
        }
        Path backupRoot = WorldLotteryPaths.backupRoot();
        if (backupRoot == null) {
            return StartResult.failed("备份失败: 世界路径无效");
        }
        String displayPrefix = WorldLotteryPaths.backupDisplayPrefix();

        if (!BACKUP_RUNNING.compareAndSet(false, true)) {
            return StartResult.alreadyRunning();
        }

        try {
            if (!PlayerLotteryStore.get().flushAll()) {
                BACKUP_RUNNING.set(false);
                return StartResult.failed("备份失败: 玩家资产写入未完成");
            }
            if (!LocalTitleStore.get().flushAll()) {
                BACKUP_RUNNING.set(false);
                return StartResult.failed("备份失败: 称号数据写入未完成");
            }
        } catch (Exception e) {
            BACKUP_RUNNING.set(false);
            HabiLotteryMod.LOGGER.error("lottery backup pre-flush failed", e);
            return StartResult.failed("备份失败: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
        }

        ExecutorService target = acquireExecutor();
        if (target == null) {
            BACKUP_RUNNING.set(false);
            return StartResult.failed("备份失败: 服务器正在关闭");
        }

        try {
            target.execute(() -> {
                Result result;
                try {
                    result = createZipArchive(source, backupRoot, displayPrefix, MAX_RETAINED_BACKUPS);
                } catch (Throwable t) {
                    HabiLotteryMod.LOGGER.error("lottery background backup failed", t);
                    result = Result.fail("备份失败: " + (t.getMessage() == null ? t.toString() : t.getMessage()));
                } finally {
                    BACKUP_RUNNING.set(false);
                }
                deliverResult(server, onComplete, result);
            });
            return StartResult.started();
        } catch (RejectedExecutionException rejected) {
            BACKUP_RUNNING.set(false);
            return StartResult.failed("备份失败: 服务器正在关闭");
        }
    }

    /**
     * Synchronous backup entry point (tests/tools): flushes dirty stores, archives
     * {@code world/habitrain_lottery} into a compressed {@code .zip} under
     * {@link WorldLotteryPaths#backupRoot()}, and enforces {@link #MAX_RETAINED_BACKUPS}.
     */
    public static Result createTimestampedBackup() {
        return createTimestampedBackup(MAX_RETAINED_BACKUPS);
    }

    static Result createTimestampedBackup(int maxRetained) {
        if (!WorldLotteryPaths.ready()) {
            return Result.fail("备份失败: 世界未加载");
        }
        Path source = WorldLotteryPaths.root();
        if (source == null || !Files.isDirectory(source)) {
            return Result.fail("备份失败: habitrain_lottery 不存在");
        }
        Path backupRoot = WorldLotteryPaths.backupRoot();
        if (backupRoot == null) {
            return Result.fail("备份失败: 世界路径无效");
        }
        String displayPrefix = WorldLotteryPaths.backupDisplayPrefix();

        if (!BACKUP_RUNNING.compareAndSet(false, true)) {
            return Result.fail("已有备份正在进行中，请稍候");
        }
        try {
            if (!PlayerLotteryStore.get().flushAll()) {
                return Result.fail("备份失败: 玩家资产写入未完成");
            }
            if (!LocalTitleStore.get().flushAll()) {
                return Result.fail("备份失败: 称号数据写入未完成");
            }
            return createZipArchive(source, backupRoot, displayPrefix, maxRetained);
        } catch (Exception e) {
            HabiLotteryMod.LOGGER.error("lottery backup failed", e);
            return Result.fail("备份失败: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
        } finally {
            BACKUP_RUNNING.set(false);
        }
    }

    private static Result createZipArchive(Path source, Path backupRoot, String displayPrefix, int maxRetained) {
        try {
            Files.createDirectories(backupRoot);
            String ts = LocalDateTime.now().format(TS);
            Path dest = resolveBackupFolder(backupRoot, ts + ".zip");
            int n = 0;
            while (dest != null && Files.exists(dest)) {
                n++;
                dest = resolveBackupFolder(backupRoot, ts + "-" + n + ".zip");
                if (n > 1000) {
                    return Result.fail("备份失败: 无法分配归档名");
                }
            }
            if (dest == null || !isUnder(backupRoot, dest)) {
                return Result.fail("备份失败: 目标路径越界");
            }
            try {
                zipTree(source, dest);
            } catch (Exception zipEx) {
                deleteFileOrTreeBestEffort(dest);
                deleteFileOrTreeBestEffort(partialDir(dest));
                throw zipEx;
            }
            pruneOldBackups(backupRoot, dest, maxRetained);
            String prefix = displayPrefix == null || displayPrefix.isBlank() ? "backups/lottery/" : displayPrefix;
            String rel = prefix + dest.getFileName();
            HabiLotteryMod.LOGGER.info("Created compressed lottery backup at {}", dest);
            return Result.ok("备份已创建: " + rel, dest);
        } catch (Exception e) {
            HabiLotteryMod.LOGGER.error("lottery backup failed", e);
            return Result.fail("备份失败: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
        }
    }

    /**
     * Archive {@code source} into {@code destZip} by writing {@code destZip.partial} first,
     * then atomically moving it into place. Acquires {@link LocalMatchRecordStore#writeLock()}
     * only while reading {@code records/} so match-record I/O is not blocked for the full walk.
     */
    public static void zipTree(Path source, Path destZip) throws IOException {
        if (source == null || !Files.isDirectory(source)) {
            throw new IOException("source missing: " + source);
        }
        if (destZip == null) {
            throw new IOException("dest missing");
        }
        Path sourceAbs = source.toAbsolutePath().normalize();
        Path destAbs = destZip.toAbsolutePath().normalize();
        if (destAbs.getFileName() == null) {
            throw new IOException("dest has no file name: " + destAbs);
        }
        Path parent = destAbs.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path partial = partialDir(destAbs);
        if (partial == null || (parent != null && !isUnder(parent, partial))) {
            throw new IOException("partial dest escaped: " + partial);
        }
        deleteFileOrTreeBestEffort(partial);
        if (Files.exists(destAbs)) {
            throw new IOException("dest exists: " + destAbs);
        }
        try {
            zipTreeInto(sourceAbs, partial, parent);
            try {
                Files.move(partial, destAbs, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(partial, destAbs, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            deleteFileOrTreeBestEffort(partial);
            if (e instanceof IOException io) {
                throw io;
            }
            throw new IOException(e);
        }
    }

    private static void zipTreeInto(Path sourceAbs, Path partialZip, Path excludedBackupDir) throws IOException {
        Path recordsDir = sourceAbs.resolve("records").normalize();
        Path excludedNorm = excludedBackupDir == null ? null : excludedBackupDir.toAbsolutePath().normalize();
        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(partialZip)))) {
            zos.setLevel(Deflater.BEST_SPEED);
            walkIntoZip(sourceAbs, sourceAbs, zos, recordsDir, excludedNorm);
            if (Files.isDirectory(recordsDir)) {
                synchronized (LocalMatchRecordStore.writeLock()) {
                    if (Files.isDirectory(recordsDir)) {
                        walkIntoZip(sourceAbs, recordsDir, zos, null, excludedNorm);
                    }
                }
            }
        }
    }

    private static void walkIntoZip(
            Path rootAbs,
            Path startDir,
            ZipOutputStream zos,
            Path skipSubtree,
            Path excludedBackupDir) throws IOException {
        Files.walkFileTree(startDir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (attrs.isSymbolicLink()) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                Path norm = dir.toAbsolutePath().normalize();
                if (skipSubtree != null && norm.equals(skipSubtree)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                if (excludedBackupDir != null && norm.equals(excludedBackupDir)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (attrs.isSymbolicLink() || !attrs.isRegularFile()) {
                    return FileVisitResult.CONTINUE;
                }
                Path fileName = file.getFileName();
                if (fileName != null && isTransientFile(fileName.toString())) {
                    return FileVisitResult.CONTINUE;
                }
                Path normFile = file.toAbsolutePath().normalize();
                if (!normFile.startsWith(rootAbs) || normFile.equals(rootAbs)) {
                    throw new IOException("backup source escaped root: " + file);
                }
                String entryName = toZipEntryName(rootAbs.relativize(normFile));
                if (entryName.isEmpty() || entryName.startsWith("..") || entryName.contains("/../")) {
                    throw new IOException("unsafe backup entry path: " + entryName);
                }
                writeFileEntryWithRetry(normFile, entryName, attrs, zos);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) throws IOException {
                if (exc instanceof NoSuchFileException) {
                    return FileVisitResult.CONTINUE;
                }
                Path fileName = file != null ? file.getFileName() : null;
                if (fileName != null && isTransientFile(fileName.toString())) {
                    return FileVisitResult.CONTINUE;
                }
                throw exc;
            }
        });
    }

    private static void writeFileEntryWithRetry(
            Path file,
            String entryName,
            BasicFileAttributes attrs,
            ZipOutputStream zos) throws IOException {
        long size = attrs.size();
        for (int attempt = 1; attempt <= FILE_READ_RETRIES; attempt++) {
            try {
                if (size <= IN_MEMORY_READ_LIMIT) {
                    byte[] bytes = Files.readAllBytes(file);
                    ZipEntry entry = new ZipEntry(entryName);
                    entry.setLastModifiedTime(attrs.lastModifiedTime());
                    zos.putNextEntry(entry);
                    zos.write(bytes);
                    zos.closeEntry();
                    return;
                }
                try (InputStream in = Files.newInputStream(file)) {
                    ZipEntry entry = new ZipEntry(entryName);
                    entry.setLastModifiedTime(attrs.lastModifiedTime());
                    zos.putNextEntry(entry);
                    in.transferTo(zos);
                    zos.closeEntry();
                    return;
                }
            } catch (NoSuchFileException vanished) {
                // Concurrent atomic replace/cleanup removed a transient file mid-walk; safe to skip.
                return;
            } catch (FileSystemException transientLock) {
                if (attempt >= FILE_READ_RETRIES) {
                    throw transientLock;
                }
                try {
                    Thread.sleep(FILE_READ_RETRY_BACKOFF_MS * attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("backup interrupted while reading " + file, interrupted);
                }
            }
        }
    }

    static void pruneOldBackups(Path backupRoot, Path keepArchive, int maxRetained) {
        if (backupRoot == null || !Files.isDirectory(backupRoot) || maxRetained <= 0) {
            return;
        }
        Path keepNorm = keepArchive == null ? null : keepArchive.toAbsolutePath().normalize();
        List<Path> archives = new ArrayList<>();
        try (var stream = Files.list(backupRoot)) {
            for (Path entry : stream.toList()) {
                Path fileName = entry.getFileName();
                if (fileName == null) {
                    continue;
                }
                String name = fileName.toString();
                if (name.endsWith(".zip.partial") && Files.isRegularFile(entry)) {
                    try {
                        Files.deleteIfExists(entry);
                    } catch (IOException ignored) {
                    }
                    continue;
                }
                if (Files.isRegularFile(entry) && BACKUP_ZIP_NAME.matcher(name).matches()) {
                    archives.add(entry.toAbsolutePath().normalize());
                }
            }
        } catch (IOException e) {
            HabiLotteryMod.LOGGER.warn("Failed listing backups for retention prune in {}: {}", backupRoot, e.toString());
            return;
        }
        if (archives.size() <= maxRetained) {
            return;
        }
        archives.sort(Comparator
                .<Path, Boolean>comparing(p -> keepNorm != null && p.equals(keepNorm), Comparator.reverseOrder())
                .thenComparing(Comparator.comparingLong(LotteryBackupService::safeLastModifiedMillis).reversed())
                .thenComparing(p -> p.getFileName().toString(), Comparator.reverseOrder()));
        for (int i = maxRetained; i < archives.size(); i++) {
            Path old = archives.get(i);
            if (keepNorm != null && old.equals(keepNorm)) {
                continue;
            }
            try {
                if (Files.deleteIfExists(old)) {
                    HabiLotteryMod.LOGGER.info("Pruned old lottery backup archive {}", old.getFileName());
                }
            } catch (IOException e) {
                HabiLotteryMod.LOGGER.warn("Failed pruning old backup {}: {}", old, e.toString());
            }
        }
    }

    private static long safeLastModifiedMillis(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException e) {
            return 0L;
        }
    }

    private static boolean isTransientFile(String fileName) {
        return fileName.endsWith(".tmp") || fileName.endsWith(".partial");
    }

    private static String toZipEntryName(Path relativePath) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < relativePath.getNameCount(); i++) {
            if (i > 0) {
                sb.append('/');
            }
            sb.append(relativePath.getName(i).toString());
        }
        return sb.toString();
    }

    private static ExecutorService acquireExecutor() {
        synchronized (EXECUTOR_LOCK) {
            if (shuttingDown) {
                if (executor != null && executor.isTerminated()) {
                    executor = null;
                    shuttingDown = false;
                } else {
                    return null;
                }
            }
            if (executor == null || executor.isShutdown()) {
                executor = Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "habitrain-lottery-backup");
                    t.setDaemon(true);
                    return t;
                });
            }
            return executor;
        }
    }

    private static void deliverResult(MinecraftServer server, Consumer<Result> onComplete, Result result) {
        if (onComplete == null) {
            return;
        }
        Runnable task = () -> {
            try {
                onComplete.accept(result);
            } catch (Throwable t) {
                HabiLotteryMod.LOGGER.error("lottery backup completion callback failed", t);
            }
        };
        if (server != null) {
            try {
                server.execute(task);
                return;
            } catch (Throwable ignored) {
                // Server already shutting down; result was already logged above.
                return;
            }
        }
        task.run();
    }

    /**
     * Waits for any in-flight background backup during {@code SERVER_STOPPING} before world paths
     * are cleared. Safe to call repeatedly; lazily recreates its worker on a later world load.
     */
    public static void shutdownAndAwait() {
        shutdownAndAwait(30L, TimeUnit.SECONDS);
    }

    public static boolean shutdownAndAwait(long timeout, TimeUnit unit) {
        ExecutorService current;
        synchronized (EXECUTOR_LOCK) {
            shuttingDown = true;
            current = executor;
        }
        boolean clean = true;
        try {
            if (current != null) {
                current.shutdown();
                try {
                    if (!current.awaitTermination(Math.max(1L, timeout), unit)) {
                        clean = false;
                        HabiLotteryMod.LOGGER.warn(
                                "LotteryBackupService did not finish within {} {}; forcing shutdownNow",
                                timeout, unit);
                        current.shutdownNow();
                    }
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    clean = false;
                    current.shutdownNow();
                }
            }
        } finally {
            synchronized (EXECUTOR_LOCK) {
                if (current == null || current.isTerminated()) {
                    if (executor == current) {
                        executor = null;
                    }
                    shuttingDown = false;
                    BACKUP_RUNNING.set(false);
                }
            }
        }
        return clean;
    }

    /**
     * Copy {@code source} into {@code dest} by filling {@code dest.partial} first, then renaming.
     * Retained for utility callers and regression tests.
     */
    public static void copyTree(Path source, Path dest) throws IOException {
        if (source == null || !Files.isDirectory(source)) {
            throw new IOException("source missing: " + source);
        }
        if (dest == null) {
            throw new IOException("dest missing");
        }
        Path destAbs = dest.toAbsolutePath().normalize();
        if (destAbs.getFileName() == null) {
            throw new IOException("dest has no file name: " + destAbs);
        }
        Path parent = destAbs.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path partial = partialDir(destAbs);
        if (partial == null || (parent != null && !isUnder(parent, partial))) {
            throw new IOException("partial dest escaped: " + partial);
        }
        deleteTreeBestEffort(partial);
        if (Files.exists(destAbs)) {
            throw new IOException("dest exists: " + destAbs);
        }
        try {
            copyTreeInto(source, partial);
            try {
                Files.move(partial, destAbs, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(partial, destAbs, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            deleteTreeBestEffort(partial);
            if (e instanceof IOException io) {
                throw io;
            }
            throw new IOException(e);
        }
    }

    static Path resolveBackupFolder(Path backupRoot, String folderName) {
        if (backupRoot == null || folderName == null || folderName.isBlank()) {
            return null;
        }
        if (folderName.equals(".") || folderName.equals("..") || folderName.contains("..")) {
            return null;
        }
        for (int i = 0; i < folderName.length(); i++) {
            char c = folderName.charAt(i);
            if (c == '/' || c == '\\' || c == '\0' || c == ':') {
                return null;
            }
        }
        Path rootAbs = backupRoot.toAbsolutePath().normalize();
        Path dest = rootAbs.resolve(folderName).normalize();
        if (!isUnder(rootAbs, dest)) {
            return null;
        }
        return dest;
    }

    static boolean isUnder(Path root, Path candidate) {
        if (root == null || candidate == null) {
            return false;
        }
        Path r = root.toAbsolutePath().normalize();
        Path c = candidate.toAbsolutePath().normalize();
        return c.startsWith(r) && !c.equals(r);
    }

    static Path partialDir(Path dest) {
        if (dest == null) {
            return null;
        }
        Path abs = dest.toAbsolutePath().normalize();
        Path name = abs.getFileName();
        if (name == null) {
            return null;
        }
        return abs.resolveSibling(name.toString() + ".partial");
    }

    private static void copyTreeInto(Path source, Path dest) throws IOException {
        Path destAbs = dest.toAbsolutePath().normalize();
        Files.createDirectories(destAbs);
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Path rel = source.relativize(dir);
                Path target = destAbs.resolve(rel.toString()).normalize();
                if (!target.startsWith(destAbs)) {
                    throw new IOException("backup copy escaped dest: " + rel);
                }
                Files.createDirectories(target);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Path fileName = file.getFileName();
                if (fileName != null && fileName.toString().endsWith(".tmp")) {
                    return FileVisitResult.CONTINUE;
                }
                Path rel = source.relativize(file);
                Path target = destAbs.resolve(rel.toString()).normalize();
                if (!target.startsWith(destAbs)) {
                    throw new IOException("backup copy escaped dest: " + rel);
                }
                Files.createDirectories(target.getParent());
                try {
                    Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
                } catch (NoSuchFileException vanished) {
                    // Concurrent atomic move/cleanup deleted a transient file mid-walk; safe to skip.
                    return FileVisitResult.CONTINUE;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) throws IOException {
                if (exc instanceof NoSuchFileException) {
                    return FileVisitResult.CONTINUE;
                }
                Path fileName = file != null ? file.getFileName() : null;
                if (fileName != null && fileName.toString().endsWith(".tmp")) {
                    return FileVisitResult.CONTINUE;
                }
                throw exc;
            }
        });
    }

    private static void deleteFileOrTreeBestEffort(Path target) {
        if (target == null || !Files.exists(target)) {
            return;
        }
        if (Files.isDirectory(target)) {
            deleteTreeBestEffort(target);
            return;
        }
        try {
            Files.deleteIfExists(target);
        } catch (IOException e) {
            HabiLotteryMod.LOGGER.warn("Failed to clean partial backup file at {}: {}", target, e.toString());
        }
    }

    /** Best-effort recursive delete used to scrub a partial backup snapshot. */
    static void deleteTreeBestEffort(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    try {
                        Files.deleteIfExists(file);
                    } catch (IOException ignored) {
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException exc) {
                    try {
                        Files.deleteIfExists(dir);
                    } catch (IOException ignored) {
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            HabiLotteryMod.LOGGER.warn("Failed to clean partial backup at {}: {}", root, e.toString());
        }
    }
}
