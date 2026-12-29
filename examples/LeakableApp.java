import java.util.ArrayList;
import java.util.List;

/**
 * Standalone workload that intentionally retains payloads for LeakWatch PID checks.
 * Run with: java -cp out LeakableApp [max-retained-mb]
 */
public final class LeakableApp {
    private static final int PAYLOADS_PER_BATCH = 512;
    private static final int BYTES_PER_PAYLOAD = 1024;
    private static final long BATCH_INTERVAL_MS = 1000;
    private static final List<Payload> RETAINED = new ArrayList<>();

    private LeakableApp() {
    }

    public static void main(String[] args) throws InterruptedException {
        System.setProperty("java.rmi.server.hostname", "127.0.0.1");
        int maxRetainedMb = parseMaxRetainedMb(args);
        long maxPayloads = (maxRetainedMb * 1024L * 1024L) / BYTES_PER_PAYLOAD;

        System.out.printf("LeakableApp PID=%d; retaining up to %d MB. Press Ctrl+C to stop.%n",
                ProcessHandle.current().pid(), maxRetainedMb);

        while (true) {
            long remaining = maxPayloads - RETAINED.size();
            int batchSize = (int) Math.min(PAYLOADS_PER_BATCH, Math.max(remaining, 0));
            for (int i = 0; i < batchSize; i++) {
                RETAINED.add(new Payload(BYTES_PER_PAYLOAD));
            }

            System.out.printf("Retained payloads=%d, approximately %.2f MB%n",
                    RETAINED.size(),
                    (RETAINED.size() * (double) BYTES_PER_PAYLOAD) / (1024 * 1024));
            Thread.sleep(BATCH_INTERVAL_MS);
        }
    }

    private static int parseMaxRetainedMb(String[] args) {
        if (args.length > 1) {
            throw new IllegalArgumentException("Usage: LeakableApp [max-retained-mb]");
        }
        int maxMb = args.length == 0 ? 64 : Integer.parseInt(args[0]);
        if (maxMb < 1 || maxMb > 1024) {
            throw new IllegalArgumentException("max-retained-mb must be between 1 and 1024");
        }
        return maxMb;
    }

    private static final class Payload {
        private final byte[] data;

        private Payload(int size) {
            data = new byte[size];
        }
    }
}
