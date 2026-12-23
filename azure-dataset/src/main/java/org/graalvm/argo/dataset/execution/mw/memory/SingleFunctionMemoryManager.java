package org.graalvm.argo.dataset.execution.mw.memory;

import org.graalvm.argo.dataset.execution.Environment;
import org.graalvm.argo.dataset.execution.mw.entity.Function;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class SingleFunctionMemoryManager implements AbstractMemoryManager {

    private final Map<String, Function> functions;
    /**
     * Number of VMs used by all functions. Updated when a request starts or finishes, so that
     * checking a worker does not have to iterate over all its functions. Like the network code
     * that delivers responses, this assumes a single-threaded execution.
     */
    private int totalVMs;

    public SingleFunctionMemoryManager() {
        functions = new ConcurrentHashMap<>();
    }

    @Override
    public void startRequest(String ownerName, String functionName, int memory) {
        Function f = functions.computeIfAbsent(functionName, k -> new Function(functionName, memory));
        totalVMs -= countVMs(f);
        f.addInvocation();
        totalVMs += countVMs(f);
    }

    @Override
    public void finishRequest(String ownerName, String functionName) {
        Function f = functions.get(functionName);
        totalVMs -= countVMs(f);
        f.removeInvocation();
        totalVMs += countVMs(f);
    }

    @Override
    public boolean canAccommodateRequest(String ownerName, String functionName, int memory) {
        Function f = functions.get(functionName);
        if (f == null || f.getInvocations() == 0) {
            // This function has never been invoked OR currently it doesn't have active invocations
            // -> it doesn't have active VMs for collocation.
            return getCurrentMemoryConsumption() + Environment.VM_MEMORY <= Environment.MAX_MEMORY_PER_WORKER_MB;
        } else {
            // This function has active invocations -> try to collocate.
            int lastVMOccupancy = (f.memory * f.getInvocations()) % Environment.VM_MEMORY;
            if (lastVMOccupancy == 0 || lastVMOccupancy + memory > Environment.VM_MEMORY) {
                // All workers are at max occupancy OR we overshoot max occupancy by adding this request.
                return getCurrentMemoryConsumption() + Environment.VM_MEMORY <= Environment.MAX_MEMORY_PER_WORKER_MB;
            }
            // We can collocate -> no need to allocate new VM.
            return true;
        }
    }

    @Override
    public int getCurrentMemoryConsumption() {
        return totalVMs * Environment.VM_MEMORY;
    }

    private static int countVMs(Function f) {
        int cinv = f.getInvocations();
        // Adapted from https://stackoverflow.com/a/21830188
        return cinv > 0 ? ((f.memory * cinv) + Environment.VM_MEMORY - 1) / Environment.VM_MEMORY : 0;
    }
}
