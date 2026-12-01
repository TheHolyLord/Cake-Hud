package com.ctt.healthdisplay.storage;

import org.slf4j.LoggerFactory;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** 串行写入，只保留一份等待中的完整快照。提交方负责先冻结快照。 */
public final class LatestSaveWriter {
    private final ExecutorService executor;
    private Runnable pending;
    private boolean draining;

    public LatestSaveWriter(String name) {
        executor = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, name);
            thread.setDaemon(true);
            return thread;
        });
    }

    public synchronized void submit(Runnable save) {
        pending = save;
        if (!draining) {
            draining = true;
            executor.execute(this::drain);
        }
    }

    private void drain() {
        while (true) {
            Runnable save;
            synchronized (this) {
                save = pending;
                pending = null;
                if (save == null) {
                    draining = false;
                    return;
                }
            }
            try {
                save.run();
            } catch (RuntimeException ex) {
                LoggerFactory.getLogger(LatestSaveWriter.class).warn("统计保存失败", ex);
            }
        }
    }

    /** 停止接收保存，给最后一份快照留出完成写入的时间。 */
    public boolean close() {
        executor.shutdown();
        try {
            return executor.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
