package audit;

import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.List;
import workflow.Workflow;
import workflow.WorkflowDatasetIO;
import workflow.WTask;

/** Process-level helpers: real serialization mutation and an OS file lock. */
public final class SharedInputCacheRegression {
    public static void main(String[] args) throws Exception {
        if(args[0].equals("mutate-runtime")) {
            Path input = Paths.get(args[1]);
            List<Workflow> workflows = WorkflowDatasetIO.readWorkflows(input);
            WTask first = workflows.get(0).getTaskList().get(0);
            first.setRealBaseExecutionTime(Math.addExact(first.getRealBaseExecutionTime(), 1));
            WorkflowDatasetIO.writeWorkflows(input, workflows);
            System.out.println("MUTATED_REAL_RUNTIME");
        } else if(args[0].equals("hold-lock")) {
            Path lock = Paths.get(args[1]), ready = Paths.get(args[2]), release = Paths.get(args[3]);
            Files.createDirectories(lock.toAbsolutePath().getParent());
            try(FileChannel channel = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                    FileLock held = channel.lock()) {
                Files.write(ready, "LOCK_READY\n".getBytes(StandardCharsets.UTF_8));
                long deadline = System.nanoTime() + 30_000_000_000L;
                while(!Files.exists(release)) {
                    if(System.nanoTime() >= deadline) throw new IllegalStateException("Test failed to release helper lock");
                    Thread.sleep(10);
                }
            }
            System.out.println("LOCK_RELEASED");
        } else throw new IllegalArgumentException(args[0]);
    }
}
