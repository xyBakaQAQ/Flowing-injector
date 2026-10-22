import com.sun.tools.attach.VirtualMachine;

/**
 * Tiny attach helper: loads a java agent into a running JVM by pid, using the
 * official HotSpot attach mechanism (the work runs on the target JVM's own
 * Attach Listener thread — no foreign thread ever attaches to the JVM).
 *
 * Usage: java -cp AttachAgent.jar AttachAgent <pid> <agent.jar> [options]
 */
public class AttachAgent {
    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("usage: AttachAgent <pid> <agent.jar> [options]");
            System.exit(1);
        }
        VirtualMachine vm = VirtualMachine.attach(args[0]);
        try {
            vm.loadAgent(args[1], args.length > 2 ? args[2] : "");
            var properties = vm.getSystemProperties();
            if (!"true".equals(properties.getProperty("flowing.agent.loaded"))) {
                throw new IllegalStateException(properties.getProperty("flowing.agent.error",
                        "Flowing did not become ready; see flowing-agent.log"));
            }
            System.out.println("Flowing initialized");
        } finally {
            vm.detach();
        }
    }
}
