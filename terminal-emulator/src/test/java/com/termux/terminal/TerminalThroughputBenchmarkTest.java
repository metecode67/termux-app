package com.termux.terminal;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Throughput benchmark for {@link TerminalEmulator#append(byte[], int)}.
 *
 * Skipped unless the {@code TERMINAL_BENCHMARK} environment variable is set to {@code 1}, so
 * normal unit test runs stay fast:
 *
 * <pre>
 *   TERMINAL_BENCHMARK=1 ./gradlew :terminal-emulator:testDebugUnitTest \
 *       --tests com.termux.terminal.TerminalThroughputBenchmarkTest -i
 * </pre>
 *
 * Every workload is a realistic shape of terminal output: plain scrolling text (`cat`), SGR coloured
 * output (`ls --color`, compilers), multi-byte UTF-8 (CJK and emoji) and full screen cursor
 * addressed redraws (`htop`, `vim`).
 */
public class TerminalThroughputBenchmarkTest extends TerminalTestCase {

    private static final int COLUMNS = 120;
    private static final int ROWS = 40;
    private static final int WORKLOAD_BYTES = 4 * 1024 * 1024;
    private static final int WARMUP_ROUNDS = 3;
    private static final int MEASURED_ROUNDS = 5;
    /** Size of the chunks fed to the emulator, matching the TerminalSession read buffer. */
    private static final int CHUNK_SIZE = 4096;

    private static boolean isEnabled() {
        return "1".equals(System.getenv("TERMINAL_BENCHMARK"));
    }

    public void testPlainAsciiScrolling() {
        if (!isEnabled()) return;
        StringBuilder sb = new StringBuilder();
        int line = 0;
        while (sb.length() < WORKLOAD_BYTES) {
            sb.append("line ").append(line++).append(": The quick brown fox jumps over the lazy dog 0123456789 abcdefghijklmnopqrstuvwxyz\r\n");
        }
        run("plain-ascii", sb.toString());
    }

    public void testSgrColouredOutput() {
        if (!isEnabled()) return;
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (sb.length() < WORKLOAD_BYTES) {
            sb.append("\033[1;34mdirectory").append(i).append("\033[0m  ")
                .append("\033[32mexecutable").append(i).append("\033[0m  ")
                .append("\033[38;5;208mwarning:\033[0m ")
                .append("\033[38;2;10;200;120mtruecolor text ").append(i).append("\033[0m\r\n");
            i++;
        }
        run("sgr-coloured", sb.toString());
    }

    public void testCjkAndEmoji() {
        if (!isEnabled()) return;
        StringBuilder sb = new StringBuilder();
        while (sb.length() < WORKLOAD_BYTES / 3) {
            sb.append("终端模拟器的性能测试 日本語のテキスト 한국어 텍스트 😀🚀✨ café naïve résumé\r\n");
        }
        run("cjk-emoji", sb.toString());
    }

    public void testFullScreenRedraw() {
        if (!isEnabled()) return;
        StringBuilder sb = new StringBuilder();
        int frame = 0;
        while (sb.length() < WORKLOAD_BYTES) {
            sb.append("\033[H");
            for (int row = 1; row <= ROWS; row++) {
                sb.append("\033[").append(row).append(";1H")
                    .append("\033[7m").append(String.format(Locale.ROOT, "%5d", frame)).append("\033[27m ")
                    .append("cpu[||||||||||||||||        ").append(row).append("%] mem[|||||||    ]\033[K");
            }
            frame++;
        }
        run("full-screen-redraw", sb.toString());
    }

    private void run(String name, String workload) {
        byte[] bytes = workload.getBytes(StandardCharsets.UTF_8);

        for (int i = 0; i < WARMUP_ROUNDS; i++) feed(bytes);

        long best = Long.MAX_VALUE;
        long total = 0;
        for (int i = 0; i < MEASURED_ROUNDS; i++) {
            long elapsed = feed(bytes);
            best = Math.min(best, elapsed);
            total += elapsed;
        }

        double bestMBps = (bytes.length / (1024.0 * 1024.0)) / (best / 1e9);
        double avgMs = (total / (double) MEASURED_ROUNDS) / 1e6;
        System.out.println(String.format(Locale.ROOT,
            "BENCHMARK %-20s bytes=%d best=%.1fms avg=%.1fms throughput=%.1f MiB/s",
            name, bytes.length, best / 1e6, avgMs, bestMBps));
    }

    private long feed(byte[] bytes) {
        withTerminalSized(COLUMNS, ROWS);
        byte[] chunk = new byte[CHUNK_SIZE];
        long start = System.nanoTime();
        for (int offset = 0; offset < bytes.length; offset += CHUNK_SIZE) {
            int length = Math.min(CHUNK_SIZE, bytes.length - offset);
            System.arraycopy(bytes, offset, chunk, 0, length);
            mTerminal.append(chunk, length);
        }
        return System.nanoTime() - start;
    }

}
