package me.rrs.discordutils.scheduler;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Unified scheduler abstraction that transparently supports both Paper/Spigot
 * and Folia's regionized schedulers without throwing UnsupportedOperationException.
 */
public final class TaskScheduler {

    private static final boolean FOLIA = detectFolia();

    private final Plugin plugin;
    private final Set<TaskHandle> activeTasks = ConcurrentHashMap.newKeySet();

    public TaskScheduler(Plugin plugin) {
        this.plugin = plugin;
    }

    private static boolean detectFolia() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        }
    }

    public boolean isFolia() {
        return FOLIA;
    }

    public TaskHandle runAsync(Runnable task) {
        if (FOLIA) {
            ScheduledTask scheduled = Bukkit.getAsyncScheduler().runNow(plugin, ignored -> task.run());
            return track(scheduled::cancel);
        }
        BukkitTask scheduled = Bukkit.getScheduler().runTaskAsynchronously(plugin, task);
        return track(scheduled::cancel);
    }

    public TaskHandle runGlobal(Runnable task) {
        if (FOLIA) {
            ScheduledTask scheduled = Bukkit.getGlobalRegionScheduler().run(plugin, ignored -> task.run());
            return track(scheduled::cancel);
        }
        BukkitTask scheduled = Bukkit.getScheduler().runTask(plugin, task);
        return track(scheduled::cancel);
    }

    public TaskHandle runTimerAsync(Runnable task, long initialDelaySeconds, long periodSeconds) {
        long safeInitial = Math.max(0L, initialDelaySeconds);
        long safePeriod = Math.max(1L, periodSeconds);

        if (FOLIA) {
            ScheduledTask scheduled = Bukkit.getAsyncScheduler().runAtFixedRate(
                    plugin,
                    ignored -> task.run(),
                    safeInitial,
                    safePeriod,
                    TimeUnit.SECONDS
            );
            return track(scheduled::cancel);
        }
        BukkitTask scheduled = Bukkit.getScheduler().runTaskTimerAsynchronously(
                plugin,
                task,
                safeInitial * 20L,
                safePeriod * 20L
        );
        return track(scheduled::cancel);
    }

    public void cancelAll() {
        for (TaskHandle handle : activeTasks) {
            try {
                handle.cancel();
            } catch (Exception ignored) {
            }
        }
        activeTasks.clear();
    }

    private TaskHandle track(Runnable cancelAction) {
        TaskHandle handle = new TaskHandle() {
            @Override
            public void cancel() {
                activeTasks.remove(this);
                cancelAction.run();
            }
        };
        activeTasks.add(handle);
        return handle;
    }

    @FunctionalInterface
    public interface TaskHandle {
        void cancel();
    }
}
