package org.graalvm.argo.dataset.execution.mw.memory;

import org.graalvm.argo.dataset.execution.Environment;
import org.graalvm.argo.dataset.execution.mw.entity.Function;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class OwnerCollocationMemoryManager implements AbstractMemoryManager {

    private final Map<String, Owner> owners;
    /**
     * Number of VMs used by all owners. Updated when a request starts or finishes, so that
     * checking a worker does not have to iterate over all its owners and functions. Like the
     * network code that delivers responses, this assumes a single-threaded execution.
     */
    private int totalVMs;

    public OwnerCollocationMemoryManager() {
        owners = new ConcurrentHashMap<>();
    }

    @Override
    public void startRequest(String ownerName, String functionName, int memory) {
        Owner owner = owners.computeIfAbsent(ownerName, k -> new Owner());
        Function f = owner.functions.computeIfAbsent(functionName, k -> new Function(functionName, memory));
        f.addInvocation();
        updateOwnerMemory(owner, f.memory);
    }

    @Override
    public void finishRequest(String ownerName, String functionName) {
        Owner owner = owners.get(ownerName);
        Function f = owner.functions.get(functionName);
        f.removeInvocation();
        updateOwnerMemory(owner, -f.memory);
    }

    @Override
    public boolean canAccommodateRequest(String ownerName, String functionName, int memory) {
        Owner owner = owners.get(ownerName);
        if (owner == null) {
            // This owner has never had his functions invoked -> no active VMs for collocation.
            return getCurrentMemoryConsumption() + Environment.VM_MEMORY <= Environment.MAX_MEMORY_PER_WORKER_MB;
        }
        int ownerInvocationsMemory = owner.memory;
        int lastVMOccupancy = ownerInvocationsMemory % Environment.VM_MEMORY;
        if (ownerInvocationsMemory == 0 || lastVMOccupancy == 0 || lastVMOccupancy + memory > Environment.VM_MEMORY) {
            // This owner has no active invocations and VMs OR all workers are at max occupancy OR we overshoot
            // max occupancy by adding this request.
            return getCurrentMemoryConsumption() + Environment.VM_MEMORY <= Environment.MAX_MEMORY_PER_WORKER_MB;
        }
        // We can collocate -> no need to allocate new VM.
        return true;
    }

    @Override
    public int getCurrentMemoryConsumption() {
        return totalVMs * Environment.VM_MEMORY;
    }

    private void updateOwnerMemory(Owner owner, int delta) {
        totalVMs -= countVMs(owner.memory);
        owner.memory += delta;
        totalVMs += countVMs(owner.memory);
    }

    private static int countVMs(int ownerMemory) {
        // Adapted from https://stackoverflow.com/a/21830188
        return ownerMemory != 0 ? (ownerMemory + Environment.VM_MEMORY - 1) / Environment.VM_MEMORY : 0;
    }

    private static class Owner {
        private final Map<String, Function> functions = new ConcurrentHashMap<>();
        /** Total memory of the active invocations of this owner. */
        private int memory;
    }
}
