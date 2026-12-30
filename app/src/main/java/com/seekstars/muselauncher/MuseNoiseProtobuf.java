package com.seekstars.muselauncher;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal protobuf wire codec matching Muse's {@code noise_transport.proto} and {@code noise_envelope.proto}.
 * Supports multi-chunk NoiseTransportFrame splitting/reassembly and unknown field skipping.
 */
final class MuseNoiseProtobuf {
    static final int SERVICE_DAEMON = 0;
    static final int SERVICE_SENTINEL = 1;
    static final int MAX_NOISE_CHUNK = 60_000;
    static final int MAX_CHUNKS = 256;
    static final int MAX_ASSEMBLY_BYTES = 4 * 1024 * 1024;

    private static final SecureRandom RANDOM = new SecureRandom();

    private MuseNoiseProtobuf() {}

    static final class Writer {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Writer varintField(int field, long value) {
            writeTag(field, 0);
            writeVarint(value);
            return this;
        }

        Writer boolField(int field, boolean value) {
            return varintField(field, value ? 1L : 0L);
        }

        Writer bytesField(int field, byte[] value) {
            if (value == null) return this;
            writeTag(field, 2);
            writeVarint(value.length);
            out.write(value, 0, value.length);
            return this;
        }

        Writer stringField(int field, String value) {
            if (value == null) return this;
            return bytesField(field, value.getBytes(StandardCharsets.UTF_8));
        }

        byte[] finish() {
            return out.toByteArray();
        }

        private void writeTag(int field, int wire) {
            writeVarint(((long) field << 3) | wire);
        }

        private void writeVarint(long value) {
            long v = value;
            while ((v & ~0x7FL) != 0) {
                out.write((int) ((v & 0x7FL) | 0x80L));
                v >>>= 7;
            }
            out.write((int) v);
        }
    }

    static final class Field {
        final int number;
        final int wireType;
        final long intValue;
        final byte[] bytesValue;

        Field(int number, int wireType, long intValue, byte[] bytesValue) {
            this.number = number;
            this.wireType = wireType;
            this.intValue = intValue;
            this.bytesValue = bytesValue;
        }

        String asString() {
            return bytesValue == null ? "" : new String(bytesValue, StandardCharsets.UTF_8);
        }
    }

    static List<Field> decode(byte[] buf) throws IOException {
        if (buf == null) throw new IOException("Null protobuf buffer");
        List<Field> fields = new ArrayList<>();
        int[] pos = {0};
        while (pos[0] < buf.length) {
            long key = readVarint(buf, pos);
            int field = (int) (key >>> 3);
            int wire = (int) (key & 7);
            if (field <= 0) throw new IOException("Invalid protobuf field 0");
            switch (wire) {
                case 0 -> fields.add(new Field(field, 0, readVarint(buf, pos), null));
                case 1 -> {
                    if (pos[0] + 8 > buf.length) throw new IOException("Truncated fixed64");
                    pos[0] += 8;
                }
                case 2 -> {
                    long lenLong = readVarint(buf, pos);
                    if (lenLong < 0 || lenLong > buf.length - pos[0]) throw new IOException("Truncated bytes");
                    int len = (int) lenLong;
                    byte[] slice = Arrays.copyOfRange(buf, pos[0], pos[0] + len);
                    pos[0] += len;
                    fields.add(new Field(field, 2, 0L, slice));
                }
                case 5 -> {
                    if (pos[0] + 4 > buf.length) throw new IOException("Truncated fixed32");
                    pos[0] += 4;
                }
                default -> throw new IOException("Unsupported protobuf wire type " + wire);
            }
        }
        return fields;
    }

    private static long readVarint(byte[] buf, int[] pos) throws IOException {
        long res = 0L;
        int shift = 0;
        while (true) {
            if (pos[0] >= buf.length) throw new IOException("Truncated varint");
            int b = buf[pos[0]++] & 0xFF;
            res |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) return res;
            shift += 7;
            if (shift > 63) throw new IOException("Varint overflow");
        }
    }

    private static Field first(List<Field> fields, int number) {
        for (Field f : fields) if (f.number == number) return f;
        return null;
    }

    /** Encode an outbound unary request into one or more NoiseTransportFrame plaintexts. */
    static List<byte[]> encodeRequestFrames(long streamId, int service, String verb, String path,
                                            Map<String, String> headers, byte[] body) throws IOException {
        Writer app = new Writer().stringField(1, verb).stringField(2, path);
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                byte[] hdr = new Writer()
                        .stringField(1, entry.getKey())
                        .stringField(2, entry.getValue())
                        .finish();
                app.bytesField(3, hdr);
            }
        }
        if (body != null && body.length > 0) app.bytesField(4, body);
        byte[] appBytes = app.boolField(5, true).finish();

        byte[] serviceFrame = new Writer()
                .varintField(1, streamId)
                .bytesField(2, appBytes)
                .finish();

        Writer sr = new Writer();
        if (service != 0) sr.varintField(1, service);
        byte[] serviceReq = sr.bytesField(2, serviceFrame).finish();

        return splitTransportFrames(serviceReq, RANDOM.nextLong(), MAX_NOISE_CHUNK);
    }

    /** Encode a ServiceResponse (for loopback tests / responder simulation). */
    static List<byte[]> encodeResponseFrames(long streamId, int status, Map<String, String> headers,
                                             byte[] body, boolean endBody, int chunkSize) throws IOException {
        Writer resp = new Writer().varintField(1, status);
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                byte[] hdr = new Writer()
                        .stringField(1, entry.getKey())
                        .stringField(2, entry.getValue())
                        .finish();
                resp.bytesField(2, hdr);
            }
        }
        if (body != null && body.length > 0) resp.bytesField(3, body);
        byte[] respBytes = resp.boolField(4, endBody).finish();

        byte[] serviceFrame = new Writer()
                .varintField(1, streamId)
                .bytesField(3, respBytes)
                .finish();

        byte[] serviceResp = new Writer().bytesField(1, serviceFrame).finish();
        return splitTransportFrames(serviceResp, RANDOM.nextLong(), Math.max(1, chunkSize));
    }

    static List<byte[]> encodeBodyChunkFrames(long streamId, byte[] data, boolean endBody) throws IOException {
        Writer chunk = new Writer();
        if (data != null && data.length > 0) chunk.bytesField(1, data);
        byte[] chunkBytes = chunk.boolField(2, endBody).finish();
        byte[] serviceFrame = new Writer()
                .varintField(1, streamId)
                .bytesField(4, chunkBytes)
                .finish();
        byte[] serviceResp = new Writer().bytesField(1, serviceFrame).finish();
        return splitTransportFrames(serviceResp, RANDOM.nextLong(), MAX_NOISE_CHUNK);
    }

    static List<byte[]> encodeResetFrames(long streamId, int code, String reason) throws IOException {
        byte[] rst = new Writer().varintField(1, code).stringField(2, reason == null ? "" : reason).finish();
        byte[] serviceFrame = new Writer().varintField(1, streamId).bytesField(5, rst).finish();
        byte[] serviceResp = new Writer().bytesField(1, serviceFrame).finish();
        return splitTransportFrames(serviceResp, RANDOM.nextLong(), MAX_NOISE_CHUNK);
    }

    static List<byte[]> splitTransportFrames(byte[] payload, long chunkId, int chunkSize) throws IOException {
        if (payload.length > MAX_ASSEMBLY_BYTES) throw new IOException("Payload exceeds Noise assembly limit");
        int total = Math.max(1, (payload.length + chunkSize - 1) / chunkSize);
        if (total > MAX_CHUNKS) throw new IOException("Payload exceeds Noise max chunk count");
        List<byte[]> frames = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            int start = i * chunkSize;
            int end = Math.min(payload.length, start + chunkSize);
            byte[] slice = Arrays.copyOfRange(payload, start, end);
            frames.add(new Writer()
                    .varintField(1, chunkId)
                    .varintField(2, i)
                    .varintField(3, total)
                    .bytesField(4, slice)
                    .finish());
        }
        return frames;
    }

    static final class DecodedRequest {
        final int service;
        final long streamId;
        final String verb;
        final String path;
        final Map<String, String> headers;
        final byte[] body;
        final boolean endBody;

        DecodedRequest(int service, long streamId, String verb, String path,
                       Map<String, String> headers, byte[] body, boolean endBody) {
            this.service = service;
            this.streamId = streamId;
            this.verb = verb;
            this.path = path;
            this.headers = headers;
            this.body = body;
            this.endBody = endBody;
        }
    }

    static DecodedRequest decodeServiceRequest(byte[] rawServiceRequest) throws IOException {
        List<Field> sr = decode(rawServiceRequest);
        Field svcF = first(sr, 1);
        int service = svcF != null ? (int) svcF.intValue : 0;
        Field sfF = first(sr, 2);
        if (sfF == null || sfF.bytesValue == null) throw new IOException("Missing ServiceFrame");
        List<Field> sf = decode(sfF.bytesValue);
        Field sidF = first(sf, 1);
        long streamId = sidF != null ? sidF.intValue : 0L;
        Field reqF = first(sf, 2);
        if (reqF == null || reqF.bytesValue == null) throw new IOException("Missing ApplicationRequest");
        List<Field> req = decode(reqF.bytesValue);
        Field verbF = first(req, 1);
        Field pathF = first(req, 2);
        Map<String, String> headers = new LinkedHashMap<>();
        for (Field f : req) {
            if (f.number == 3 && f.bytesValue != null) {
                List<Field> hf = decode(f.bytesValue);
                Field k = first(hf, 1);
                Field v = first(hf, 2);
                if (k != null) headers.put(k.asString(), v != null ? v.asString() : "");
            }
        }
        Field bodyF = first(req, 4);
        Field endF = first(req, 5);
        return new DecodedRequest(service, streamId,
                verbF != null ? verbF.asString() : "",
                pathF != null ? pathF.asString() : "",
                headers,
                bodyF != null && bodyF.bytesValue != null ? bodyF.bytesValue : new byte[0],
                endF != null && endF.intValue != 0L);
    }

    enum EventKind { RESPONSE, BODY_CHUNK, RESET }

    static final class StreamEvent {
        final EventKind kind;
        final long streamId;
        final int status;
        final byte[] data;
        final boolean endBody;
        final int resetCode;
        final String resetReason;

        StreamEvent(EventKind kind, long streamId, int status, byte[] data,
                    boolean endBody, int resetCode, String resetReason) {
            this.kind = kind;
            this.streamId = streamId;
            this.status = status;
            this.data = data;
            this.endBody = endBody;
            this.resetCode = resetCode;
            this.resetReason = resetReason;
        }
    }

    /** Stateful per-connection chunk reassembler for NoiseTransportFrame payloads. */
    static final class Reassembler {
        private static final class Pending {
            final int total;
            final Map<Integer, byte[]> parts = new HashMap<>();
            int size;
            Pending(int total) { this.total = total; }
        }

        private final Map<Long, Pending> assemblies = new HashMap<>();
        private int totalBufferedBytes;

        /** Feed one decrypted NoiseTransportFrame; returns the full inner payload once complete, else null. */
        byte[] acceptTransportFrame(byte[] plain) throws IOException {
            List<Field> nf = decode(plain);
            Field idF = first(nf, 1);
            Field idxF = first(nf, 2);
            Field totalF = first(nf, 3);
            Field partF = first(nf, 4);
            long chunkId = idF != null ? idF.intValue : 0L;
            int idx = idxF != null ? (int) idxF.intValue : 0;
            int rawTotal = totalF != null ? (int) totalF.intValue : 1;
            int total = rawTotal <= 0 ? 1 : rawTotal;
            byte[] part = partF != null && partF.bytesValue != null ? partF.bytesValue : new byte[0];

            if (total == 1) {
                if (part.length > MAX_ASSEMBLY_BYTES) throw new IOException("Noise frame exceeds limit");
                return part;
            }
            if (total > MAX_CHUNKS || idx < 0 || idx >= total) {
                throw new IOException("Invalid Noise chunk metadata");
            }
            if (assemblies.size() >= 16 && !assemblies.containsKey(chunkId)) {
                throw new IOException("Too many concurrent Noise chunk assemblies");
            }
            Pending pending = assemblies.computeIfAbsent(chunkId, k -> new Pending(total));
            if (pending.total != total) throw new IOException("Mismatched Noise chunk total");
            byte[] prev = pending.parts.put(idx, part);
            int delta = part.length - (prev != null ? prev.length : 0);
            if (pending.size + delta > MAX_ASSEMBLY_BYTES || totalBufferedBytes + delta > MAX_ASSEMBLY_BYTES) {
                assemblies.remove(chunkId);
                throw new IOException("Noise reassembly exceeded max size");
            }
            pending.size += delta;
            totalBufferedBytes += delta;
            if (pending.parts.size() < total) return null;

            assemblies.remove(chunkId);
            totalBufferedBytes -= pending.size;
            ByteArrayOutputStream joined = new ByteArrayOutputStream(pending.size);
            for (int i = 0; i < total; i++) {
                byte[] chunk = pending.parts.get(i);
                if (chunk == null) throw new IOException("Missing Noise chunk " + i);
                joined.write(chunk, 0, chunk.length);
            }
            return joined.toByteArray();
        }

        void clear() {
            assemblies.clear();
            totalBufferedBytes = 0;
        }
    }

    static StreamEvent decodeServiceResponse(byte[] rawServiceResponse) throws IOException {
        List<Field> sr = decode(rawServiceResponse);
        Field sfF = first(sr, 1);
        if (sfF == null || sfF.bytesValue == null) return null;
        List<Field> sf = decode(sfF.bytesValue);
        Field sidF = first(sf, 1);
        long streamId = sidF != null ? sidF.intValue : 0L;

        Field respF = first(sf, 3);
        if (respF != null && respF.bytesValue != null) {
            List<Field> rf = decode(respF.bytesValue);
            Field statusF = first(rf, 1);
            int status = statusF != null ? (int) statusF.intValue : 200;
            Field bodyF = first(rf, 3);
            byte[] body = bodyF != null && bodyF.bytesValue != null ? bodyF.bytesValue : new byte[0];
            Field endF = first(rf, 4);
            boolean endBody = endF != null && endF.intValue != 0L;
            return new StreamEvent(EventKind.RESPONSE, streamId, status, body, endBody, 0, "");
        }
        Field bcF = first(sf, 4);
        if (bcF != null && bcF.bytesValue != null) {
            List<Field> bf = decode(bcF.bytesValue);
            Field dataF = first(bf, 1);
            byte[] data = dataF != null && dataF.bytesValue != null ? dataF.bytesValue : new byte[0];
            Field endF = first(bf, 2);
            boolean endBody = endF != null && endF.intValue != 0L;
            return new StreamEvent(EventKind.BODY_CHUNK, streamId, 0, data, endBody, 0, "");
        }
        Field rstF = first(sf, 5);
        if (rstF != null && rstF.bytesValue != null) {
            List<Field> rst = decode(rstF.bytesValue);
            Field codeF = first(rst, 1);
            Field reasonF = first(rst, 2);
            return new StreamEvent(EventKind.RESET, streamId, 0, new byte[0], true,
                    codeF != null ? (int) codeF.intValue : 0,
                    reasonF != null ? reasonF.asString() : "");
        }
        return null;
    }
}
