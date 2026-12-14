package com.seekstars.muselauncher;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.Random;

/** 通过 SOCKS5 UDP ASSOCIATE 做一次 DNS A 查询，判断节点是否真的承载 UDP/DNS。 */
public final class SocksUdpDnsCheck {

    public static final class Result {
        public final boolean ok;
        public final String stage;
        public final long ms;

        public Result(boolean ok, String stage, long ms) {
            this.ok = ok;
            this.stage = stage;
            this.ms = ms;
        }
    }

    private SocksUdpDnsCheck() {}

    public static Result check(String socksHost, int socksPort, String dnsServerIpv4, int dnsPort,
                               String qname, int timeoutMs) {
        int id = new Random().nextInt(0xFFFF) & 0xFFFF;
        return check(socksHost, socksPort, dnsServerIpv4, dnsPort, qname, timeoutMs, id);
    }

    static Result check(String socksHost, int socksPort, String dnsServerIpv4, int dnsPort,
                        String qname, int timeoutMs, int queryId) {
        long start = System.currentTimeMillis();
        Socket tcp = null;
        DatagramSocket udp = null;
        try {
            // 1. TCP 连接
            tcp = new Socket();
            try {
                tcp.connect(new InetSocketAddress(socksHost, socksPort), timeoutMs);
            } catch (SocketTimeoutException te) {
                return fail("timeout", start);
            } catch (Exception e) {
                return fail("connect", start);
            }
            tcp.setSoTimeout(timeoutMs);
            InputStream in = tcp.getInputStream();
            OutputStream out = tcp.getOutputStream();

            // 2. 问候
            out.write(new byte[]{0x05, 0x01, 0x00});
            out.flush();
            byte[] greet = new byte[2];
            readFully(in, greet, 2);
            if (greet[0] != 0x05 || greet[1] != 0x00) {
                return fail("greeting", start);
            }

            // 3. UDP ASSOCIATE
            out.write(new byte[]{0x05, 0x03, 0x00, 0x01, 0, 0, 0, 0, 0, 0});
            out.flush();
            byte[] head = new byte[4];
            readFully(in, head, 4);
            if (head[0] != 0x05 || head[1] != 0x00) {
                return fail("associate", start);
            }
            int atyp = head[3] & 0xFF;
            String relayHost;
            if (atyp == 0x01) {
                byte[] a = new byte[4];
                readFully(in, a, 4);
                relayHost = (a[0] & 0xFF) + "." + (a[1] & 0xFF) + "." + (a[2] & 0xFF) + "." + (a[3] & 0xFF);
            } else if (atyp == 0x03) {
                int len = in.read();
                if (len < 0) return fail("relay", start);
                byte[] a = new byte[len];
                readFully(in, a, len);
                relayHost = new String(a, "US-ASCII");
            } else if (atyp == 0x04) {
                byte[] a = new byte[16];
                readFully(in, a, 16);
                relayHost = InetAddress.getByAddress(a).getHostAddress();
            } else {
                return fail("relay", start);
            }
            byte[] portB = new byte[2];
            readFully(in, portB, 2);
            int relayPort = ((portB[0] & 0xFF) << 8) | (portB[1] & 0xFF);
            if (relayHost == null || relayHost.isEmpty() || relayHost.equals("0.0.0.0")) {
                relayHost = socksHost;
            }
            if (relayPort == 0) return fail("relay", start);

            // 4. 发送 UDP 数据报
            udp = new DatagramSocket();
            udp.setSoTimeout(timeoutMs);
            byte[] dns = dnsQuery(queryId, qname);
            byte[] dg = socksUdpDatagram(dnsServerIpv4, dnsPort, dns);
            InetAddress relayAddr = InetAddress.getByName(relayHost);
            udp.send(new DatagramPacket(dg, dg.length, relayAddr, relayPort));

            // 5. 接收并校验
            byte[] buf = new byte[1500];
            DatagramPacket pkt = new DatagramPacket(buf, buf.length);
            try {
                udp.receive(pkt);
            } catch (SocketTimeoutException te) {
                return fail("timeout", start);
            }
            int hdr = socksUdpHeaderLength(buf, pkt.getLength());
            if (hdr < 0) return fail("bad-response", start);
            if (!isDnsResponse(buf, hdr, pkt.getLength() - hdr, queryId)) {
                return fail("bad-response", start);
            }
            return new Result(true, "ok", System.currentTimeMillis() - start);
        } catch (SocketTimeoutException te) {
            return fail("timeout", start);
        } catch (Exception e) {
            return fail("io", start);
        } finally {
            if (udp != null) try { udp.close(); } catch (Exception ignored) {}
            if (tcp != null) try { tcp.close(); } catch (Exception ignored) {}
        }
    }

    private static Result fail(String stage, long start) {
        return new Result(false, stage, System.currentTimeMillis() - start);
    }

    private static void readFully(InputStream in, byte[] b, int len) throws Exception {
        int off = 0;
        while (off < len) {
            int n = in.read(b, off, len - off);
            if (n < 0) throw new java.io.EOFException();
            off += n;
        }
    }

    // ---- 纯函数辅助（便于单测） ----

    /** 构造 DNS A 查询报文。 */
    static byte[] dnsQuery(int id, String qname) {
        String name = qname == null ? "" : qname;
        if (name.endsWith(".")) name = name.substring(0, name.length() - 1);
        String[] labels = name.isEmpty() ? new String[0] : name.split("\\.");
        int qlen = 12 + 1 + 4; // header + root + qtype/qclass
        for (String l : labels) qlen += 1 + l.length();
        byte[] b = new byte[qlen];
        int p = 0;
        b[p++] = (byte) ((id >> 8) & 0xFF);
        b[p++] = (byte) (id & 0xFF);
        b[p++] = 0x01; // RD
        b[p++] = 0x00;
        b[p++] = 0x00; b[p++] = 0x01; // QDCOUNT
        b[p++] = 0x00; b[p++] = 0x00;
        b[p++] = 0x00; b[p++] = 0x00;
        b[p++] = 0x00; b[p++] = 0x00;
        for (String l : labels) {
            byte[] lb = l.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            b[p++] = (byte) (lb.length & 0xFF);
            System.arraycopy(lb, 0, b, p, lb.length);
            p += lb.length;
        }
        b[p++] = 0x00;
        b[p++] = 0x00; b[p++] = 0x01; // A
        b[p++] = 0x00; b[p++] = 0x01; // IN
        return b;
    }

    /** 校验 DNS 响应：ID 一致、QR=1、RCODE=0。 */
    static boolean isDnsResponse(byte[] data, int off, int len, int id) {
        if (data == null || len < 12 || off < 0 || off + len > data.length) return false;
        int rid = ((data[off] & 0xFF) << 8) | (data[off + 1] & 0xFF);
        if (rid != (id & 0xFFFF)) return false;
        int flags = ((data[off + 2] & 0xFF) << 8) | (data[off + 3] & 0xFF);
        if ((flags & 0x8000) == 0) return false; // QR
        if ((flags & 0x000F) != 0) return false; // RCODE
        return true;
    }

    /** 构造 SOCKS5 UDP 数据报（RSV=0, FRAG=0, ATYP=1）。 */
    static byte[] socksUdpDatagram(String ipv4, int port, byte[] payload) {
        String[] parts = ipv4.split("\\.");
        byte[] b = new byte[10 + payload.length];
        b[0] = 0x00; b[1] = 0x00; // RSV
        b[2] = 0x00; // FRAG
        b[3] = 0x01; // ATYP IPv4
        for (int i = 0; i < 4; i++) b[4 + i] = (byte) (Integer.parseInt(parts[i]) & 0xFF);
        b[8] = (byte) ((port >> 8) & 0xFF);
        b[9] = (byte) (port & 0xFF);
        System.arraycopy(payload, 0, b, 10, payload.length);
        return b;
    }

    /** 返回 SOCKS5 UDP 头长度；非法返回 -1（FRAG 必须为 0）。 */
    static int socksUdpHeaderLength(byte[] data, int len) {
        if (data == null || len < 4) return -1;
        if (data[0] != 0x00 || data[1] != 0x00) return -1;
        if (data[2] != 0x00) return -1; // FRAG
        int atyp = data[3] & 0xFF;
        if (atyp == 0x01) {
            return len >= 10 ? 10 : -1;
        } else if (atyp == 0x03) {
            if (len < 5) return -1;
            int dlen = data[4] & 0xFF;
            int total = 5 + dlen + 2;
            return len >= total ? total : -1;
        } else if (atyp == 0x04) {
            return len >= 22 ? 22 : -1;
        }
        return -1;
    }
}
