package com.seekstars.muselauncher;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * 本机 mixed 入口（127.0.0.1:1081）：看第一个字节分流，
 * 0x05 转给核心的 SOCKS5 入口，其余转给核心的 HTTP 入口。
 * 只做字节转发，协议与认证都在 Xray-core 里完成。
 */
final class MixedProxyServer {

    private final int listenPort;
    private final int socksPort;
    private final int httpPort;
    private ServerSocket server;
    private volatile boolean running;

    MixedProxyServer(int listenPort, int socksPort, int httpPort) {
        this.listenPort = listenPort;
        this.socksPort = socksPort;
        this.httpPort = httpPort;
    }

    synchronized void start() throws IOException {
        if (isRunning()) return;
        ServerSocket s = new ServerSocket();
        s.setReuseAddress(true); // 必须在 bind 前，重启时不等 TIME_WAIT
        s.bind(new InetSocketAddress("127.0.0.1", listenPort), 64);
        server = s;
        running = true;
        Thread t = new Thread(this::acceptLoop, "mixed-proxy");
        t.setDaemon(true);
        t.start();
    }

    synchronized void stop() {
        running = false;
        if (server != null) {
            try { server.close(); } catch (IOException ignored) {}
            server = null;
        }
    }

    boolean isRunning() {
        ServerSocket s = server;
        return running && s != null && !s.isClosed();
    }

    private void acceptLoop() {
        ServerSocket srv = server;
        if (srv == null) return;
        while (running && server == srv) {
            try {
                Socket client = srv.accept();
                Thread t = new Thread(() -> handle(client), "mixed-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                // socket 已关就退出；旧代码 running 仍为 true 时会忙等自旋
                if (!running || srv.isClosed()) return;
                try { Thread.sleep(50); } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private void handle(Socket client) {
        Socket upstream = null;
        try {
            client.setTcpNoDelay(true);
            InputStream in = client.getInputStream();
            int first = in.read();
            if (first < 0) {
                client.close();
                return;
            }
            upstream = new Socket();
            // 核心还没起来时快速失败，不让连接线程无限挂着
            upstream.connect(new InetSocketAddress(
                    "127.0.0.1", first == 0x05 ? socksPort : httpPort), 3000);
            upstream.setTcpNoDelay(true);
            OutputStream upOut = upstream.getOutputStream();
            upOut.write(first);
            upOut.flush();
            Socket up = upstream;
            Thread back = new Thread(() -> {
                relayQuietly(up, client);
                closeQuietly(client);
                closeQuietly(up);
            }, "mixed-back");
            back.setDaemon(true);
            back.start();
            relay(in, upOut);
        } catch (IOException ignored) {
        } finally {
            closeQuietly(client);
            closeQuietly(upstream);
        }
    }

    private static void relayQuietly(Socket from, Socket to) {
        try {
            relay(from.getInputStream(), to.getOutputStream());
        } catch (IOException ignored) {
        }
    }

    private static void relay(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) >= 0) {
            if (n == 0) continue;
            out.write(buf, 0, n);
            out.flush();
        }
    }

    private static void closeQuietly(Socket s) {
        if (s != null) {
            try { s.close(); } catch (IOException ignored) {}
        }
    }
}
