package com.termux.app.device;

import android.content.Context;

import androidx.annotation.NonNull;

import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
public class CommandRouterTest {

    /** Captures output as text, prefixing stderr lines with "!". */
    private static final class Capture {
        final ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        final ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        final CommandOutput out = new CommandOutput(frame -> {
            ByteArrayOutputStream target = frame[0] == DeviceApiProtocol.FRAME_STDOUT ? stdout :
                frame[0] == DeviceApiProtocol.FRAME_STDERR ? stderr : null;
            if (target != null) target.write(frame, DeviceApiProtocol.FRAME_HEADER_SIZE, frame.length - DeviceApiProtocol.FRAME_HEADER_SIZE);
            return true;
        });

        String stdout() { return new String(stdout.toByteArray(), StandardCharsets.UTF_8); }
        String stderr() { return new String(stderr.toByteArray(), StandardCharsets.UTF_8); }
    }

    /** A command group that records how it was invoked. */
    private static final class TestGroup implements CommandGroup {
        List<String> lastArgs;
        boolean lastJson;

        @NonNull @Override public String name() { return "test"; }
        @NonNull @Override public String summary() { return "Test commands"; }
        @NonNull @Override public String help() { return "Usage: test\n"; }

        @Override
        public void run(@NonNull CommandContext ctx, @NonNull List<String> args) throws CommandException {
            lastArgs = args;
            lastJson = ctx.json;
            switch (args.get(0)) {
                case "ok": ctx.out.println("done"); return;
                case "fail": throw CommandException.unavailable("radio is off");
                case "usage": throw CommandException.usage("bad argument");
                case "interrupted": throw new CommandException(CommandException.EXIT_INTERRUPTED, "gone");
                case "security": throw new SecurityException("need permission");
                default: throw new IllegalStateException("bug");
            }
        }
    }

    private final Context mContext = RuntimeEnvironment.getApplication();
    private final TestGroup mGroup = new TestGroup();
    private final CommandRouter mRouter = new CommandRouter(Collections.singletonList(mGroup));

    private int run(Capture capture, String... args) {
        return mRouter.run(mContext, Arrays.asList(args), false, capture.out);
    }

    @Test
    public void testTopLevelHelp() {
        Capture capture = new Capture();
        Assert.assertEquals(0, run(capture));
        Assert.assertTrue(capture.stdout().contains("Usage: nova <command>"));
        Assert.assertTrue(capture.stdout().contains("test     Test commands"));
    }

    @Test
    public void testGroupHelp() {
        Capture capture = new Capture();
        Assert.assertEquals(0, run(capture, "help", "test"));
        Assert.assertEquals("Usage: test\n", capture.stdout());

        capture = new Capture();
        Assert.assertEquals(0, run(capture, "test", "ok", "--help"));
        Assert.assertEquals("Usage: test\n", capture.stdout());

        capture = new Capture();
        Assert.assertEquals(CommandException.EXIT_USAGE, run(capture, "test"));
    }

    @Test
    public void testUnknownCommand() {
        Capture capture = new Capture();
        Assert.assertEquals(CommandException.EXIT_USAGE, run(capture, "bogus"));
        Assert.assertTrue(capture.stderr().startsWith("nova: unknown command \"bogus\""));
    }

    @Test
    public void testSuccessAndGlobalJsonFlag() {
        Capture capture = new Capture();
        Assert.assertEquals(0, run(capture, "test", "ok", "--json", "x"));
        Assert.assertEquals("done\n", capture.stdout());
        Assert.assertTrue(mGroup.lastJson);
        Assert.assertEquals(Arrays.asList("ok", "x"), mGroup.lastArgs);
    }

    @Test
    public void testArgsAfterSeparatorAreKept() {
        Capture capture = new Capture();
        Assert.assertEquals(0, run(capture, "test", "ok", "--", "--json"));
        Assert.assertFalse(mGroup.lastJson);
        Assert.assertEquals(Arrays.asList("ok", "--", "--json"), mGroup.lastArgs);
    }

    @Test
    public void testFailuresMapToExitCodes() {
        Capture capture = new Capture();
        Assert.assertEquals(CommandException.EXIT_UNAVAILABLE, run(capture, "test", "fail"));
        Assert.assertEquals("nova test: radio is off\n", capture.stderr());

        capture = new Capture();
        Assert.assertEquals(CommandException.EXIT_USAGE, run(capture, "test", "usage"));
        Assert.assertTrue(capture.stderr().contains("Run \"nova test help\" for usage."));

        capture = new Capture();
        Assert.assertEquals(CommandException.EXIT_INTERRUPTED, run(capture, "test", "interrupted"));
        Assert.assertEquals("", capture.stderr());

        capture = new Capture();
        Assert.assertEquals(CommandException.EXIT_PERMISSION, run(capture, "test", "security"));
        Assert.assertTrue(capture.stderr().contains("nova perm request"));

        capture = new Capture();
        Assert.assertEquals(CommandException.EXIT_FAILURE, run(capture, "test", "crash"));
        Assert.assertTrue(capture.stderr().contains("internal error"));
    }

    @Test
    public void testVersionJson() {
        Capture capture = new Capture();
        Assert.assertEquals(0, run(capture, "version", "--json"));
        Assert.assertTrue(capture.stdout().contains("\"protocol\": \"" + DeviceApiProtocol.MAGIC + "\""));
    }

    @Test
    public void testAliases() {
        CommandRouter router = DeviceApi.createRouter();
        Capture capture = new Capture();
        Assert.assertEquals(0, router.run(mContext, Arrays.asList("help", "bluetooth"), false, capture.out));
        Assert.assertTrue(capture.stdout().startsWith("Usage: nova bt"));
    }

}
