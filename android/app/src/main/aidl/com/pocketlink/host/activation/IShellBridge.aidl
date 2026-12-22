package com.pocketlink.host.activation;

/**
 * Shizuku UserService running as UID 2000 (shell).
 * Starts scrcpy-server v5.1 and bridges its abstract LocalSockets back to the host app's
 * 127.0.0.1 loopback server using a per-session random authentication token.
 */
interface IShellBridge {
    void destroy() = 16777114;

    String getServerJarSha256(String targetPath) = 1;
    boolean writeServerJarChunk(String targetPath, in byte[] data, boolean append) = 2;
    boolean startScrcpySession(
        String serverJarPath,
        String scidHex,
        String scrcpyVersion,
        int maxSize,
        int bitrate,
        int maxFps,
        int loopbackPort,
        String authTokenHex
    ) = 3;
    void stopScrcpySession() = 4;
    boolean isScrcpyRunning() = 5;
    String getLastError() = 6;
    String runShellCommand(String command, int timeoutMs) = 7;
}
