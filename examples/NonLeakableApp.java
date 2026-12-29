/**
 * Standalone workload that repeatedly allocates payloads and releases them.
 * Run with: java -cp out NonLeakableApp
 */
public final class NonLeakableApp {
    private static final int PAYLOADS_PER_BATCH = 512;
    private static final int BYTES_PER_PAYLOAD = 1024;
    private static final long BATCH_INTERVAL_MS = 1000;
    private static volatile int lastChecksum;

    private NonLeakableApp() {
    }

    public static void main(String[] args) throws InterruptedException {
        System.setProperty("java.rmi.server.hostname", "127.0.0.1");
        if (args.length != 0) {
            throw new IllegalArgumentException("Usage: NonLeakableApp");
        }

        System.out.printf("NonLeakableApp PID=%d; allocating short-lived payloads. Press Ctrl+C to stop.%n",
                ProcessHandle.current().pid());
        long batches = 0;
        while (true) {
            lastChecksum = allocateAndReleaseBatch();
            batches++;
            System.out.printf("Completed batches=%d; latest checksum=%d%n", batches, lastChecksum);
            Thread.sleep(BATCH_INTERVAL_MS);
        }
    }

    private static int allocateAndReleaseBatch() {
        int checksum = 0;
        for (int i = 0; i < PAYLOADS_PER_BATCH; i++) {
            Payload payload = new Payload(BYTES_PER_PAYLOAD);
            checksum += payload.data[0];
        }
        return checksum;
    }

    private static final class Payload {
        private final byte[] data;

        private Payload(int size) {
            data = new byte[size];
        }
    }
}
