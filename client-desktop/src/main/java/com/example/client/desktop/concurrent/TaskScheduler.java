package com.example.client.desktop.concurrent;

public interface TaskScheduler {
    void runOnMainThread(Runnable action);

    void processForegroundTasks();
}
