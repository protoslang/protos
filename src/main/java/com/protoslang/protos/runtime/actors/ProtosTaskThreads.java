/*
 * THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
 * ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
 * DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
 * DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
 * OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
 * THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
 * OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
 * THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
 * FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
 * https://github.com/protoslang/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */
package com.protoslang.protos.runtime;

import com.protoslang.protos.execution.ProtosStandaloneHostedExecution;
import com.protoslang.protos.execution.ProtosParallelRuntime;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.TruffleContext;
import com.oracle.truffle.api.TruffleLanguage;
import com.oracle.truffle.api.TruffleSafepoint.Interrupter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * The stack-preserving Task threads of one execution host.
 *
 * <p>Each started Task exclusively holds a platform Truffle thread and its stack until it ends,
 * including while parked. Completed P executions release their workers for other P executions
 * in this Context; Actor and Task-free executions keep dedicated threads. P cannot acquire foreign
 * authority, so reuse cannot carry another guest language's thread-local state between executions.
 * Virtual threads are not used: the runtime does not support
 * materializing caller frames on them, which the dispatcher needs. Execution admission stays with the resumer that hands control to a Task, so the
 * number of threads executing guest code is still bounded by the carriers; parked Tasks hold no
 * admission.
 *
 * <p>Closing posts a shutdown to every parked Task and joins every Task thread, as Truffle requires
 * before disposal. Once closed, a new segment runs on its caller as before.
 */
public final class ProtosTaskThreads {
    private static final Object STOP = new Object();
    private final TruffleLanguage.Env env;
    /* Guarded by this. */
    private final Set<ProtosTaskThread> live = new LinkedHashSet<>();
    /*
     * Guarded by this: every thread created here that may not have terminated yet. An execution
     * retires itself before its thread has fully ended, so closing joins these threads, not only
     * the live executions; Truffle requires every one of them to be complete before disposal.
     */
    private final Set<Thread> threads = new LinkedHashSet<>();
    private boolean closed;
    private long sequence;
    /* Guarded by this; allocated only when a P execution first starts. */
    private BlockingQueue<Object> pending;
    private int workers;
    private int idleWorkers;
    private long workerSequence;

    public ProtosTaskThreads(TruffleLanguage.Env env) {
        this.env = Objects.requireNonNull(env, "env");
    }

    /**
     * Runs the first segment of {@code task} on its Task thread and waits until it parks or
     * ends. The calling thread must be entered in the owning Context. Once closed, the segment
     * runs on the caller.
     */
    @TruffleBoundary
    public void run(ProtosTask task, Runnable segment) {
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(segment, "segment");
        ProtosTaskThread created = create(task);
        if (created == null) {
            segment.run();
            return;
        }
        task.attachStackThreadForRuntime(created);
        created.startAndWait(segment);
    }

    /**
     * Creates the unstarted thread of one execution, of {@code task} or Task-free when it is
     * {@code null}; {@code null} once closed. The caller starts it with {@link
     * ProtosTaskThread#startAndWait}.
     */
    @TruffleBoundary
    public ProtosTaskThread create(ProtosTask task) {
        ProtosTaskThread created = new ProtosTaskThread(this, task, env.getContext());
        long number;
        synchronized (this) {
            if (closed) {
                return null;
            }
            live.add(created);
            number = ++sequence;
            if (task != null && ProtosParallelRuntime.isIsolatedDomainForRuntime(task.owner())) {
                return created;
            }
        }
        Thread thread;
        try {
            thread =
                    env.newTruffleThreadBuilder(created::main)
                            .beforeEnter(created::beforeEnter)
                            .afterLeave(created::afterLeave)
                            .virtual(false)
                            // The same guest call-stack budget as every other guest thread.
                            .stackSize(ProtosStandaloneHostedExecution.GUEST_CALL_STACK_SIZE_BYTES)
                            .build();
        } catch (RuntimeException refused) {
            retired(created);
            throw refused;
        }
        thread.setName("protos-task-" + number);
        thread.setDaemon(true);
        created.bind(thread);
        synchronized (this) {
            threads.removeIf(earlier -> earlier.getState() == Thread.State.TERMINATED);
            threads.add(thread);
        }
        return created;
    }

    /** Submits an unbound P execution; a suspended execution never releases its worker. */
    @TruffleBoundary
    void startReusable(ProtosTaskThread execution) {
        synchronized (this) {
            if (closed) {
                execution.afterLeave();
                return;
            }
            if (pending == null) {
                pending = new LinkedBlockingQueue<>();
            }
            pending.add(execution);
            try {
                if (pending.size() > idleWorkers) {
                    startWorker();
                }
            } catch (RuntimeException | Error failure) {
                // Otherwise a worker already received the execution and answers its caller.
                if (pending.remove(execution)) {
                    execution.afterLeave();
                    throw failure;
                }
            }
        }
    }

    /* Caller holds this monitor. New workers count as idle until receiving their first unit. */
    private void startWorker() {
        Worker worker = new Worker(pending);
        Thread thread = env.newTruffleThreadBuilder(worker::main)
                .beforeEnter(worker::beforeEnter)
                .afterLeave(worker::afterLeave)
                .virtual(false)
                .stackSize(ProtosStandaloneHostedExecution.GUEST_CALL_STACK_SIZE_BYTES)
                .build();
        thread.setName("protos-task-worker-" + ++workerSequence);
        thread.setDaemon(true);
        threads.removeIf(earlier -> earlier.getState() == Thread.State.TERMINATED);
        threads.add(thread);
        workers++;
        idleWorkers++;
        try {
            thread.start();
        } catch (RuntimeException | Error failure) {
            workers--;
            idleWorkers--;
            threads.remove(thread);
            throw failure;
        }
    }

    /** A physical P worker; the execution record and all its messages remain per invocation. */
    private final class Worker {
        private final TruffleContext context = env.getContext();
        private final BlockingQueue<Object> queue;
        private ProtosTaskThread execution;
        /* Guarded by the enclosing host. */
        private boolean idle = true;

        Worker(BlockingQueue<Object> queue) {
            this.queue = queue;
        }

        private Object receive() throws InterruptedException {
            Object next = queue.poll(60, TimeUnit.SECONDS);
            if (next == null || next == STOP) {
                return STOP;
            }
            execution = (ProtosTaskThread) next;
            execution.bind(Thread.currentThread());
            synchronized (ProtosTaskThreads.this) {
                idle = false;
                idleWorkers--;
                if (closed) {
                    execution.afterLeave();
                    execution = null;
                    return STOP;
                }
                // A submission may have counted us idle after we removed this queue item.
                if (pending.size() > idleWorkers) {
                    startWorker();
                }
            }
            execution.beforeEnter();
            return next;
        }

        void beforeEnter() {
            try {
                receive();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void main() {
            while (execution != null) {
                execution.main();
                boolean[] released = {false};
                context.leaveAndEnter(null, Interrupter.THREAD_INTERRUPT, unused -> {
                    if (!released[0]) {
                        released[0] = true;
                        releaseExecution();
                    }
                    return receive();
                }, queue);
            }
        }

        /* Ends before the idle wait, so its stack cannot retain the completed Task's graph. */
        private void releaseExecution() {
            ProtosTaskThread completed = execution;
            execution = null;
            synchronized (ProtosTaskThreads.this) {
                idle = true;
                idleWorkers++;
            }
            completed.afterLeave();
        }

        void afterLeave() {
            try {
                if (execution != null) {
                    execution.afterLeave();
                    execution = null;
                }
            } finally {
                synchronized (ProtosTaskThreads.this) {
                    workers--;
                    if (idle) {
                        idleWorkers--;
                    }
                    if (!closed && pending.size() > idleWorkers) {
                        startWorker();
                    }
                    ProtosTaskThreads.this.notifyAll();
                }
            }
        }
    }

    void retired(ProtosTaskThread taskThread) {
        synchronized (this) {
            live.remove(taskThread);
            notifyAll();
        }
    }

    /**
     * Shuts down every parked Task and joins every Task thread. Must run on a thread that is not a
     * Task thread of this host.
     */
    @TruffleBoundary
    public void closeAndJoin() {
        List<ProtosTaskThread> snapshot;
        List<Thread> toJoin;
        synchronized (this) {
            closed = true;
            if (pending != null) {
                Object queued;
                while ((queued = pending.poll()) != null) {
                    if (queued instanceof ProtosTaskThread execution) {
                        execution.afterLeave();
                    }
                }
                for (int i = 0; i < workers; i++) {
                    pending.add(STOP);
                }
            }
            snapshot = new ArrayList<>(live);
            toJoin = new ArrayList<>(threads);
        }
        for (ProtosTaskThread taskThread : snapshot) {
            if (taskThread.isCurrent()) {
                throw new IllegalStateException("a Task thread cannot close its own host");
            }
            taskThread.requestShutdown();
        }
        boolean interrupted = false;
        for (Thread thread : toJoin) {
            if (thread == Thread.currentThread()) {
                throw new IllegalStateException("a Task thread cannot close its own host");
            }
            while (thread.isAlive()) {
                try {
                    thread.join();
                } catch (InterruptedException interruption) {
                    interrupted = true;
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    public synchronized int liveCountForTesting() {
        return live.size();
    }

    public synchronized long startedCountForTesting() {
        return sequence;
    }

    public synchronized List<Thread> threadsForTesting() {
        return List.copyOf(threads);
    }
}
