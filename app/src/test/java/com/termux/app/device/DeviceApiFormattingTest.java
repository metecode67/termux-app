package com.termux.app.device;

import com.termux.app.device.bluetooth.BleUuids;
import com.termux.app.device.net.WifiController;

import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class DeviceApiFormattingTest {

    @Test
    public void testJsonSerialization() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", "quote\" back\\slash\nnew\u0001line");
        map.put("rssi", -67);
        map.put("ratio", 2.5);
        map.put("whole", 3.0);
        map.put("enabled", true);
        map.put("missing", null);
        map.put("list", Arrays.asList(1, "two"));
        map.put("empty", Collections.emptyList());
        Assert.assertEquals("{\"name\":\"quote\\\" back\\\\slash\\nnew\\u0001line\",\"rssi\":-67,\"ratio\":2.5," +
            "\"whole\":3,\"enabled\":true,\"missing\":null,\"list\":[1,\"two\"],\"empty\":[]}", Json.toJson(map));
        Assert.assertEquals("{\n  \"a\": [\n    1\n  ]\n}", Json.toPrettyJson(Collections.singletonMap("a", Collections.singletonList(1))));
        Assert.assertEquals("null", Json.toJson(Double.NaN));
    }

    @Test
    public void testArgsParsing() throws Exception {
        Args args = Args.parse(Arrays.asList("AA:BB", "-d", "5", "--name=Watch", "--all", "--min-rssi", "-70", "-80", "--", "--literal"),
            Args.names("duration", "name", "min-rssi"), Args.aliases("d", "duration"));
        Assert.assertEquals(Arrays.asList("AA:BB", "-80", "--literal"), args.positionals());
        Assert.assertEquals(5000, args.durationMillisOption("duration", 0, 60_000));
        Assert.assertEquals("Watch", args.option("name"));
        Assert.assertEquals(-70, args.intOption("min-rssi", 0, -127, 0));
        Assert.assertTrue(args.flag("all"));
        Assert.assertFalse(args.flag("keep"));
    }

    @Test
    public void testArgsErrors() {
        assertUsageError(() -> Args.parse(Collections.singletonList("-x"), Args.names(), Args.aliases()));
        assertUsageError(() -> Args.parse(Collections.singletonList("--name"), Args.names("name"), Args.aliases()));
        assertUsageError(() -> Args.parse(Collections.singletonList("--all=1"), Args.names(), Args.aliases()));
        assertUsageError(() -> Args.parse(Collections.singletonList("--limit=x"), Args.names("limit"), Args.aliases())
            .intOption("limit", 0, 0, 10));
        assertUsageError(() -> Args.parse(Collections.emptyList(), Args.names(), Args.aliases()).requirePositional(0, "address"));
    }

    private interface ThrowingRunnable {
        void run() throws CommandException;
    }

    private static void assertUsageError(ThrowingRunnable runnable) {
        try {
            runnable.run();
            Assert.fail("Expected usage error");
        } catch (CommandException e) {
            Assert.assertEquals(CommandException.EXIT_USAGE, e.exitCode);
        }
    }

    @Test
    public void testTextFormatting() {
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("le", true);
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("enabled", false);
        map.put("link_speed", 433);
        map.put("dns", Arrays.asList("1.1.1.1", "8.8.8.8"));
        map.put("name", null);
        map.put("features", nested);
        Assert.assertEquals("Enabled     no\nLink speed  433\nDns         1.1.1.1, 8.8.8.8\nName        -\nFeatures:\n  Le  yes\n",
            TextFormat.keyValues(map));

        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("address", "AA:BB:CC:DD:EE:FF");
        row.put("name", "Watch");
        rows.add(row);
        Assert.assertEquals("ADDRESS            NAME\nAA:BB:CC:DD:EE:FF  Watch\n",
            TextFormat.table(rows, new String[]{"address", "name"}, new String[]{"ADDRESS", "NAME"}));
    }

    @Test
    public void testBytes() {
        Assert.assertArrayEquals(new byte[]{0x01, (byte) 0xff}, Bytes.fromHex("0x01FF"));
        Assert.assertArrayEquals(new byte[]{0x01, (byte) 0xff}, Bytes.fromHex("01:ff"));
        Assert.assertArrayEquals(new byte[]{0x01, (byte) 0xff}, Bytes.fromHex("01 ff"));
        Assert.assertEquals("01ff", Bytes.toHex(new byte[]{0x01, (byte) 0xff}));
        Assert.assertEquals("Pixel", Bytes.toPrintableText("Pixel\0\0".getBytes()));
        Assert.assertNull(Bytes.toPrintableText(new byte[]{0x01, 0x02}));
        Assert.assertNull(Bytes.toPrintableText(new byte[]{(byte) 0xc3}));
        Assert.assertEquals(Long.valueOf(0x0164), Bytes.toUnsignedLittleEndian(new byte[]{0x64, 0x01}));
        Assert.assertNull(Bytes.toUnsignedLittleEndian(new byte[5]));
        Assert.assertEquals("64  \"d\"  (100)", Bytes.describeLine(new byte[]{0x64}));
        try {
            Bytes.fromHex("abc");
            Assert.fail();
        } catch (IllegalArgumentException expected) {
            // Expected.
        }
        try {
            Bytes.fromHex("zz");
            Assert.fail();
        } catch (IllegalArgumentException expected) {
            // Expected.
        }
    }

    @Test
    public void testBleUuids() {
        UUID battery = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb");
        Assert.assertEquals(battery, BleUuids.parse("2a19"));
        Assert.assertEquals(battery, BleUuids.parse("0x2A19"));
        Assert.assertEquals(battery, BleUuids.parse("00002a19"));
        Assert.assertEquals(battery, BleUuids.parse("00002a19-0000-1000-8000-00805f9b34fb"));
        Assert.assertEquals("2a19", BleUuids.format(battery));
        Assert.assertEquals("2a19 (Battery Level)", BleUuids.describe(battery));
        Assert.assertEquals(0x2902, BleUuids.toShort(BleUuids.CCCD));

        UUID custom = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e");
        Assert.assertEquals(-1, BleUuids.toShort(custom));
        Assert.assertEquals(custom.toString(), BleUuids.format(custom));
        try {
            BleUuids.parse("not-a-uuid");
            Assert.fail();
        } catch (IllegalArgumentException expected) {
            // Expected.
        }
    }

    @Test
    public void testWifiHelpers() {
        Assert.assertEquals("WPA2", WifiController.security("[WPA2-PSK-CCMP][ESS]"));
        Assert.assertEquals("WPA2/WPA3", WifiController.security("[WPA2-PSK-CCMP][RSN-PSK+SAE-CCMP][ESS]"));
        Assert.assertEquals("WPA3", WifiController.security("[RSN-SAE-CCMP][ESS]"));
        Assert.assertEquals("WPA/WPA2", WifiController.security("[WPA-PSK-TKIP][WPA2-PSK-CCMP][ESS]"));
        Assert.assertEquals("WPA2 Enterprise", WifiController.security("[WPA2-EAP-CCMP][ESS]"));
        Assert.assertEquals("WEP", WifiController.security("[WEP][ESS]"));
        Assert.assertEquals("Open", WifiController.security("[ESS]"));

        Assert.assertEquals(1, WifiController.channel(2412));
        Assert.assertEquals(13, WifiController.channel(2472));
        Assert.assertEquals(14, WifiController.channel(2484));
        Assert.assertEquals(36, WifiController.channel(5180));
        Assert.assertEquals(165, WifiController.channel(5825));
        Assert.assertEquals(1, WifiController.channel(5955));
        Assert.assertEquals("2.4 GHz", WifiController.band(2437));
        Assert.assertEquals("5 GHz", WifiController.band(5180));
        Assert.assertEquals("6 GHz", WifiController.band(5955));

        Assert.assertEquals(4, WifiController.signalBars(-40));
        Assert.assertEquals(0, WifiController.signalBars(-100));
        Assert.assertEquals(2, WifiController.signalBars(-75));
    }

}
