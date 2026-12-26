/* APL-1.0 licensed work; see LICENSE.TXT. */
package com.protoslang.protos.execution;

import static org.junit.jupiter.api.Assertions.*;

import com.protoslang.protos.runtime.ProtosActivation;
import com.protoslang.protos.runtime.io.ProtosFileValue;
import com.protoslang.protos.runtime.io.ProtosFilesystemValue;
import com.protoslang.protos.runtime.ProtosObjectValue;
import com.protoslang.protos.runtime.ProtosPrelude;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.IdentityHashMap;
import java.util.List;
import org.junit.jupiter.api.Test;

class ProtosFilesystemParallelTransferTest {
    @Test
    void liveAuthorityAndAuthorityBearingDescendantsHaveNoPTransferContract()
            throws Exception {
        ProtosPrelude prelude =
                new ProtosCoreBootstrap().bootstrap(Path.of("protos", "lib", "core"));
        ProtosActivation activation = prelude.newModuleActivation();

        Class<?> transfer =
                Class.forName(
                        "com.protoslang.protos.execution.ProtosParallelRuntime$Transfer");
        Method copy =
                transfer.getDeclaredMethod(
                        "copy", Object.class, ProtosActivation.class, IdentityHashMap.class);
        copy.setAccessible(true);

        for (ProtosObjectValue capability :
                List.of(new ProtosFileValue(), new ProtosFilesystemValue())) {
            assertNonParallel(copy, capability, activation);
            assertNonParallel(copy, new ProtosObjectValue(capability), activation);
        }
    }

    private static void assertNonParallel(
            Method copy, Object value, ProtosActivation activation) {
        InvocationTargetException failure =
                assertThrows(
                        InvocationTargetException.class,
                        () ->
                                copy.invoke(
                                        null,
                                        value,
                                        activation,
                                        new IdentityHashMap<Object, Object>()));
        assertNotNull(failure.getCause());
        assertEquals("NonParallel", failure.getCause().getClass().getSimpleName());
    }
}
