package com.ctt.healthdisplay.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;

/** 同目录写临时文件，完整落盘后一次替换。读取失败时保护原件。 */
public final class SafeFile {
    private static final Logger LOGGER = LoggerFactory.getLogger(SafeFile.class);
    private final Path path;
    private boolean protectedFile;

    public SafeFile(Path path) {
        this.path = path.toAbsolutePath();
    }

    @FunctionalInterface
    public interface Reader<T> {
        T read(Path path) throws IOException;
    }

    @FunctionalInterface
    public interface Writer {
        void write(Path path) throws IOException;
    }

    public synchronized <T> T load(Reader<T> reader) throws IOException {
        try {
            try {
                Files.readAttributes(path, BasicFileAttributes.class);
            } catch (NoSuchFileException missing) {
                protectedFile = false;
                return null;
            }
            T result = reader.read(path);
            if (result == null) throw new IOException("文件为空或没有有效数据");
            protectedFile = false;
            return result;
        } catch (IOException | RuntimeException ex) {
            protectedFile = true;
            throw new IOException("无法读取 " + path + "，已暂停写入以保护原件", ex);
        }
    }

    public synchronized boolean save(Writer writer) {
        if (protectedFile) return false;
        Path temporary = null;
        try {
            Files.createDirectories(path.getParent());
            temporary = Files.createTempFile(path.getParent(), path.getFileName() + ".", ".tmp");
            writer.write(temporary);
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException | RuntimeException ex) {
            LOGGER.warn("无法保存 {}", path, ex);
            return false;
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException ex) {
                    LOGGER.warn("无法删除临时文件 {}", temporary, ex);
                }
            }
        }
    }

    public synchronized void delete() throws IOException {
        if (protectedFile) throw new IOException("已保护无法读取的原文件 " + path);
        Files.deleteIfExists(path);
    }
}
