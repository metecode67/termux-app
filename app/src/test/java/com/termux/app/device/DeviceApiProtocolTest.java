package com.termux.app.device;

import org.junit.Assert;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class DeviceApiProtocolTest {

    @Test
    public void testRequestRoundTrip() throws Exception {
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put(DeviceApiProtocol.META_IS_TTY, "1");
        List<String> args = Arrays.asList("ble", "write", "AA:BB:CC:DD:EE:FF", "fff1", "--text", "hello world ✓", "", "--");

        byte[] encoded = DeviceApiProtocol.encodeRequest(metadata, args);
        DeviceApiProtocol.Request request = DeviceApiProtocol.decodeRequest(encoded, encoded.length);

        Assert.assertTrue(request.isTty());
        Assert.assertEquals(args, request.args);
    }

    @Test
    public void testRequestWithoutArgs() throws Exception {
        byte[] encoded = DeviceApiProtocol.encodeRequest(Collections.emptyMap(), Collections.emptyList());
        DeviceApiProtocol.Request request = DeviceApiProtocol.decodeRequest(encoded, encoded.length);
        Assert.assertFalse(request.isTty());
        Assert.assertTrue(request.args.isEmpty());
    }

    @Test
    public void testRejectsMalformedRequests() {
        assertRejected("");
        assertRejected("wrong-magic\0--\0");
        assertRejected(DeviceApiProtocol.MAGIC + "\0tty=1\0"); // Missing separator.
        assertRejected(DeviceApiProtocol.MAGIC + "\0--\0ble"); // Not NUL terminated.
        assertRejected(DeviceApiProtocol.MAGIC + "\0novalue\0--\0");
    }

    private static void assertRejected(String request) {
        byte[] bytes = request.getBytes(StandardCharsets.UTF_8);
        try {
            DeviceApiProtocol.decodeRequest(bytes, bytes.length);
            Assert.fail("Expected request to be rejected: " + request.replace("\0", "\\0"));
        } catch (DeviceApiProtocol.ProtocolException expected) {
            // Expected.
        }
    }

    @Test
    public void testFrameEncoding() {
        byte[] payload = "héllo".getBytes(StandardCharsets.UTF_8);
        byte[] frame = DeviceApiProtocol.encodeFrame(DeviceApiProtocol.FRAME_STDOUT, payload, 0, payload.length);
        Assert.assertEquals(DeviceApiProtocol.FRAME_HEADER_SIZE + payload.length, frame.length);
        Assert.assertEquals('O', frame[0]);
        Assert.assertEquals(payload.length, ((frame[1] & 0xFF) << 24) | ((frame[2] & 0xFF) << 16) | ((frame[3] & 0xFF) << 8) | (frame[4] & 0xFF));
        Assert.assertArrayEquals(payload, Arrays.copyOfRange(frame, 5, frame.length));
    }

    @Test
    public void testExitCodesAreSanitized() {
        Assert.assertEquals(0, DeviceApiProtocol.sanitizeExitCode(0));
        Assert.assertEquals(255, DeviceApiProtocol.sanitizeExitCode(255));
        Assert.assertEquals(1, DeviceApiProtocol.sanitizeExitCode(256));
        Assert.assertEquals(1, DeviceApiProtocol.sanitizeExitCode(-1));
        Assert.assertArrayEquals(new byte[]{'X', 0, 0, 0, 1, 3}, DeviceApiProtocol.encodeExitFrame(3));
    }

    /** Decode frames written by {@link CommandOutput} the way the native client does. */
    private static List<String> decodeFrames(byte[] stream) {
        List<String> frames = new ArrayList<>();
        int offset = 0;
        while (offset < stream.length) {
            char type = (char) stream[offset];
            int length = ((stream[offset + 1] & 0xFF) << 24) | ((stream[offset + 2] & 0xFF) << 16) |
                ((stream[offset + 3] & 0xFF) << 8) | (stream[offset + 4] & 0xFF);
            byte[] payload = Arrays.copyOfRange(stream, offset + 5, offset + 5 + length);
            frames.add(type == 'X' ? "X" + payload[0] : type + new String(payload, StandardCharsets.UTF_8));
            offset += 5 + length;
        }
        return frames;
    }

    @Test
    public void testCommandOutputFrames() {
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        CommandOutput out = new CommandOutput(frame -> {
            stream.write(frame, 0, frame.length);
            return true;
        });
        out.println("result");
        out.printlnErr("warning");
        Assert.assertTrue(out.keepAlive());
        out.exit(7);
        out.println("ignored after exit");
        out.exit(0);

        Assert.assertEquals(Arrays.asList("Oresult\n", "Ewarning\n", "K", "X7"), decodeFrames(stream.toByteArray()));
    }

    @Test
    public void testCommandOutputSplitsLargeOutput() {
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        List<Integer> frameSizes = new ArrayList<>();
        CommandOutput out = new CommandOutput(frame -> {
            frameSizes.add(frame.length - DeviceApiProtocol.FRAME_HEADER_SIZE);
            stream.write(frame, 0, frame.length);
            return true;
        });
        StringBuilder big = new StringBuilder();
        while (big.length() < DeviceApiProtocol.MAX_FRAME_PAYLOAD * 2 + 100) big.append("0123456789");
        out.print(big.toString());

        Assert.assertEquals(3, frameSizes.size());
        StringBuilder joined = new StringBuilder();
        for (String frame : decodeFrames(stream.toByteArray())) joined.append(frame.substring(1));
        Assert.assertEquals(big.toString(), joined.toString());
    }

    @Test
    public void testCommandOutputDetectsDisconnectedClient() {
        CommandOutput out = new CommandOutput(frame -> false);
        Assert.assertFalse(out.isClosed());
        out.println("lost");
        Assert.assertTrue(out.isClosed());
        Assert.assertFalse(out.keepAlive());
    }

    /** The native client has the socket path compiled in, so it must match the server's. */
    @Test
    public void testClientSocketPathMatchesServer() throws Exception {
        File androidMk = new File("src/main/cli/Android.mk");
        if (!androidMk.exists()) androidMk = new File("app/src/main/cli/Android.mk");
        String content = new String(Files.readAllBytes(androidMk.toPath()), StandardCharsets.UTF_8);
        Matcher matcher = Pattern.compile("(?m)^DEFAULT_SOCKET_PATH := (\\S+)$").matcher(content);
        Assert.assertTrue("DEFAULT_SOCKET_PATH not found in " + androidMk, matcher.find());
        Assert.assertEquals(DeviceApi.SOCKET_PATH, matcher.group(1));
    }

}
