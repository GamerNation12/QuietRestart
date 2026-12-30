package com.quietrestart;

import com.sun.jna.Function;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.management.HotSpotDiagnosticMXBean;

import java.lang.management.ManagementFactory;

/**
 * Gives a stopped server's memory back to Windows while its process only passes the console on.
 * Create it before the JVM starts to shut down, so everything it needs is loaded by then.
 */
final class MemoryTrim implements Runnable {
    private Function currentProcess;
    private Function setWorkingSet;
    private HotSpotDiagnosticMXBean vm;

    MemoryTrim() {
        try {
            vm = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
            currentProcess = Function.getFunction("kernel32", "GetCurrentProcess");
            setWorkingSet = Function.getFunction("kernel32", "SetProcessWorkingSetSize");
            currentProcess.invokePointer(new Object[0]);
        } catch (RuntimeException | LinkageError e) {
            setWorkingSet = null; // only costs memory
        }
    }

    @Override
    public void run() {
        try {
            // Without these, Java keeps up to 70% of its heap free for a server that is gone.
            vm.setVMOption("MinHeapFreeRatio", "5");
            vm.setVMOption("MaxHeapFreeRatio", "10");
        } catch (RuntimeException | LinkageError e) {
            // other JVMs may not have them
        }
        System.gc();
        if (setWorkingSet == null) return;
        try {
            // -1, -1 asks Windows to take back every page that isn't being used right now.
            Pointer all = Pointer.createConstant(Native.POINTER_SIZE == 8 ? -1L : 0xFFFFFFFFL);
            setWorkingSet.invokeInt(new Object[]{currentProcess.invokePointer(new Object[0]), all, all});
        } catch (RuntimeException | LinkageError e) {
            // only costs memory
        }
    }
}
