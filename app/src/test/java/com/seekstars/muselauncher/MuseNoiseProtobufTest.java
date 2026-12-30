package com.seekstars.muselauncher;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class MuseNoiseProtobufTest {

    @Test
    public void roundTripsSentinelUnaryRequestAndMultiChunkResponse() throws Exception {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("x-request-id", "req-123");
        headers.put("content-type", "application/json");
        byte[] reqBody = "{\"approval_id\":\"ap-1\",\"decision\":\"allow_once\"}".getBytes(StandardCharsets.UTF_8);

        List<byte[]> reqFrames = MuseNoiseProtobuf.encodeRequestFrames(
                7L, MuseNoiseProtobuf.SERVICE_SENTINEL, "POST", "/approvals/ap-1/decide", headers, reqBody);
        assertEquals(1, reqFrames.size());

        MuseNoiseProtobuf.Reassembler reqReassembler = new MuseNoiseProtobuf.Reassembler();
        byte[] rawServiceReq = reqReassembler.acceptTransportFrame(reqFrames.get(0));
        assertNotNull(rawServiceReq);

        MuseNoiseProtobuf.DecodedRequest decoded = MuseNoiseProtobuf.decodeServiceRequest(rawServiceReq);
        assertEquals(MuseNoiseProtobuf.SERVICE_SENTINEL, decoded.service);
        assertEquals(7L, decoded.streamId);
        assertEquals("POST", decoded.verb);
        assertEquals("/approvals/ap-1/decide", decoded.path);
        assertEquals("req-123", decoded.headers.get("x-request-id"));
        assertEquals("application/json", decoded.headers.get("content-type"));
        assertArrayEquals(reqBody, decoded.body);
        assertTrue(decoded.endBody);

        // Large response split across multiple NoiseTransportFrame chunks delivered out of order.
        String largeJson = "{\"pending_approvals\":[{\"approval_id\":\"ap-big\",\"summary\":\""
                + "a".repeat(2500) + "\"}]}";
        byte[] respBody = largeJson.getBytes(StandardCharsets.UTF_8);
        List<byte[]> respFrames = MuseNoiseProtobuf.encodeResponseFrames(
                7L, 200, Map.of("content-type", "application/json"), respBody, true, 512);
        assertTrue(respFrames.size() >= 5);

        MuseNoiseProtobuf.Reassembler respReassembler = new MuseNoiseProtobuf.Reassembler();
        byte[] assembled = null;
        for (int i = respFrames.size() - 1; i >= 0; i--) {
            byte[] next = respReassembler.acceptTransportFrame(respFrames.get(i));
            if (i > 0) assertNull(next);
            else assembled = next;
        }
        assertNotNull(assembled);

        MuseNoiseProtobuf.StreamEvent event = MuseNoiseProtobuf.decodeServiceResponse(assembled);
        assertNotNull(event);
        assertEquals(MuseNoiseProtobuf.EventKind.RESPONSE, event.kind);
        assertEquals(7L, event.streamId);
        assertEquals(200, event.status);
        assertTrue(event.endBody);
        assertEquals(largeJson, new String(event.data, StandardCharsets.UTF_8));
    }

    @Test
    public void decodesStreamingBodyChunksAndResets() throws Exception {
        MuseNoiseProtobuf.Reassembler r = new MuseNoiseProtobuf.Reassembler();
        List<byte[]> chunkFrames = MuseNoiseProtobuf.encodeBodyChunkFrames(
                3L, "part-2".getBytes(StandardCharsets.UTF_8), false);
        MuseNoiseProtobuf.StreamEvent chunk = MuseNoiseProtobuf.decodeServiceResponse(
                r.acceptTransportFrame(chunkFrames.get(0)));
        assertEquals(MuseNoiseProtobuf.EventKind.BODY_CHUNK, chunk.kind);
        assertEquals(3L, chunk.streamId);
        assertFalse(chunk.endBody);
        assertEquals("part-2", new String(chunk.data, StandardCharsets.UTF_8));

        List<byte[]> resetFrames = MuseNoiseProtobuf.encodeResetFrames(3L, 2, "cancelled");
        MuseNoiseProtobuf.StreamEvent rst = MuseNoiseProtobuf.decodeServiceResponse(
                r.acceptTransportFrame(resetFrames.get(0)));
        assertEquals(MuseNoiseProtobuf.EventKind.RESET, rst.kind);
        assertEquals(3L, rst.streamId);
        assertEquals(2, rst.resetCode);
        assertEquals("cancelled", rst.resetReason);
    }

    @Test
    public void rejectsMalformedChunkMetadata() {
        byte[] bad = new MuseNoiseProtobuf.Writer()
                .varintField(1, 99L)
                .varintField(2, 5L)
                .varintField(3, 2L)
                .bytesField(4, new byte[]{1, 2})
                .finish();
        MuseNoiseProtobuf.Reassembler r = new MuseNoiseProtobuf.Reassembler();
        assertThrows(IOException.class, () -> r.acceptTransportFrame(bad));
    }
}
