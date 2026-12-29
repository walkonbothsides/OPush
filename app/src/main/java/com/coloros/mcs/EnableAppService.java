package com.coloros.mcs;

import java.util.concurrent.TimeUnit;

public final class EnableAppService extends IEnableApp.Stub {
    @Override public void destroy() {
        System.exit(0);
    }

    @Override public boolean enable(String packageName, int userId) {
        return run(packageName, userId, false);
    }

    static boolean run(String packageName, int userId, boolean root) {
        if (userId < 0 || packageName == null ||
                !packageName.matches("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")) return false;
        String command = "/system/bin/pm enable --user " + userId + " " + packageName;
        ProcessBuilder builder = root ? new ProcessBuilder("su", "-c", command)
                : new ProcessBuilder(command.split(" "));
        try {
            Process process = builder.redirectErrorStream(true).start();
            try {
                return process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0;
            } finally {
                if (process.isAlive()) process.destroyForcibly();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (java.io.IOException | SecurityException unavailable) {
            return false;
        }
        return false;
    }
}
