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
package com.guillermomolina.protos.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosArrayValue;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

/**
 * Checks the identifier properties and the NFC predicate of the Protos lexer against the Unicode
 * 17.0.0 data files. The functions run as they do in the compiler: in a compiler Context, from
 * the prepared code of the packaged library.
 */
class ProtosUnicode17ConformanceTest {
    private static final String CORPUS = "/unicode/17.0.0/";
    private static final int UNICODE_LIMIT = 0x110000;

    @Test
    void identifierPropertiesMatchUnicode() throws Exception {
        BitSet start = new BitSet(UNICODE_LIMIT);
        BitSet part = new BitSet(UNICODE_LIMIT);
        for (String line : data("DerivedCoreProperties")) {
            String[] fields = line.split(";");
            switch (fields[1].strip()) {
                case "XID_Start" -> addRange(start, fields[0].strip());
                case "XID_Continue" -> addRange(part, fields[0].strip());
                default -> { }
            }
        }
        assertFalse(start.isEmpty() || part.isEmpty());
        inCompiler((unicode, activation) -> {
            assertProperty(start, unicode, "xidStartRanges", "isXidStart", activation);
            assertProperty(part, unicode, "xidContinueRanges", "isXidContinue", activation);
        });
    }

    /* Equal tables decide every scalar; the function is asked on both sides of every edge. */
    private static void assertProperty(
            BitSet expected,
            ProtosObjectValue unicode,
            String table,
            String function,
            ProtosActivation activation) {
        ProtosArrayValue ranges = (ProtosArrayValue) slot(unicode, table);
        assertEquals(ranges(expected), ranges.indexedSnapshot(), table);
        ProtosClosureValue contains = (ProtosClosureValue) slot(unicode, function);
        for (Object edge : ranges.indexedSnapshot()) {
            for (long scalar = (long) edge - 1; scalar <= (long) edge + 1; scalar++) {
                assertEquals(
                        expected.get((int) scalar),
                        ProtosClosureInvoker.invoke(contains, List.of(scalar), activation),
                        function + " " + Long.toHexString(scalar));
            }
        }
    }

    private static List<Long> ranges(BitSet members) {
        List<Long> ranges = new ArrayList<>();
        for (int first = members.nextSetBit(0); first >= 0; ) {
            int end = members.nextClearBit(first);
            ranges.add((long) first);
            ranges.add((long) end - 1);
            first = members.nextSetBit(end);
        }
        return ranges;
    }

    @Test
    void nfcPredicateMatchesTheNormalizationCorpus() throws Exception {
        // Many columns of the corpus repeat; each distinct text is asked once.
        Map<String, Boolean> cases = new LinkedHashMap<>();
        for (String line : data("NormalizationTest")) {
            if (line.startsWith("@")) {
                continue;
            }
            String[] columns = line.split(";");
            String nfc = columns[1];
            String nfkc = columns[3];
            cases.put(columns[0], columns[0].equals(nfc));
            cases.put(nfc, true);
            cases.put(columns[2], columns[2].equals(nfc));
            cases.put(nfkc, true);
            cases.put(columns[4], columns[4].equals(nfkc));
        }
        assertFalse(cases.isEmpty());
        inCompiler((unicode, activation) -> {
            ProtosClosureValue isNfc = (ProtosClosureValue) slot(unicode, "isNfc");
            Object arrayPrototype = activation.prelude().orElseThrow().arrayPrototype();
            cases.forEach((scalars, expected) -> assertEquals(
                    expected,
                    ProtosClosureInvoker.invoke(
                            isNfc,
                            List.of(new ProtosArrayValue(arrayPrototype, scalars(scalars))),
                            activation),
                    scalars));
        });
    }

    private static long[] scalars(String text) {
        return Arrays.stream(text.strip().split("\\s+"))
                .mapToLong(scalar -> Long.parseLong(scalar, 16))
                .toArray();
    }

    private static void addRange(BitSet target, String field) {
        String[] bounds = field.split("\\.\\.");
        target.set(
                Integer.parseInt(bounds[0], 16),
                Integer.parseInt(bounds[bounds.length - 1], 16) + 1);
    }

    /** The lines of one data file of the exact version, without comments and blank lines. */
    private static List<String> data(String name) throws IOException {
        InputStream raw = ProtosUnicode17ConformanceTest.class
                .getResourceAsStream(CORPUS + name + ".txt");
        assertNotNull(raw, name);
        try (BufferedReader reader =
                new BufferedReader(new InputStreamReader(raw, StandardCharsets.UTF_8))) {
            assertEquals("# " + name + "-17.0.0.txt", reader.readLine());
            return reader.lines()
                    .map(line -> line.substring(
                            0, line.indexOf('#') < 0 ? line.length() : line.indexOf('#')).strip())
                    .filter(line -> !line.isEmpty())
                    .toList();
        }
    }

    private static Object slot(ProtosObjectValue object, String name) {
        return object.readLocalSlot(name).orElseThrow();
    }

    private static void inCompiler(Check check) throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                ProtosLanguageContext.current().installSourceRecognizer(
                        source -> {
                            throw new IllegalStateException("no prepared code: " + source.getName());
                        },
                        true);
                ProtosSourceFileLoader.Reader library = path ->
                        ProtosCoreResource.readPackagedSource(path.toString().replace('\\', '/'));
                ProtosActivation activation =
                        new ProtosCoreBootstrap(new ProtosSourceFileLoader(library))
                                .bootstrap(
                                        Path.of(ProtosCoreResource.packagedSourceName("core")),
                                        ProtosStandardLibraryModuleResolver.packaged(library))
                                .newModuleActivation();
                check.run(
                        ProtosModuleRuntime.loadCanonicalModuleThroughPreludeForRuntime(
                                ProtosModuleKey.source("std:source/internal/Unicode.protos"),
                                activation),
                        activation);
            } finally {
                context.leave();
            }
        }
    }

    @FunctionalInterface
    private interface Check {
        void run(ProtosObjectValue unicode, ProtosActivation activation) throws Exception;
    }
}
