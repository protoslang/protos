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

import com.oracle.truffle.api.source.Source;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Build step that writes the prepared code of Core and the frontend as resources of the
 * application. It runs after compilation, because prepared code belongs to the exact classes that
 * wrote it, and it never executes a source or reads existing prepared code.
 */
final class ProtosPreparedCodeGenerator {
    private static final String INVENTORY = "source/internal/bootstrap/sources.txt";
    private static final String INVENTORY_PREFIX = "protos/lib/";

    /* Core also runs this source, which is not part of the frontend inventory. */
    private static final String CORE_HOST_PATHS = "core/filesystem/HostPaths.protos";

    /* Runs before the standard Object is published, and its Closures also run afterwards. */
    private static final String BEFORE_PUBLICATION = "core/Object.protos";

    private ProtosPreparedCodeGenerator() {}

    /** Arguments: the library directory and the classes directory that receives the resources. */
    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            throw new IllegalArgumentException("expected <library directory> <classes directory>");
        }
        Path library = Path.of(args[0]);
        Path output = Path.of(args[1]);
        List<String> names = sourceNames(library);
        List<String> index = new ArrayList<>();
        index.add(ProtosPreparedCodeLibrary.classesFingerprint(output));
        try (ProtosPolyglotExecutionContext context =
                ProtosPolyglotExecutionContext.open(
                        InputStream.nullInputStream(),
                        OutputStream.nullOutputStream(),
                        OutputStream.nullOutputStream())) {
            context.callEntered(() -> {
                try {
                    for (String name : names) {
                        index.add(write(library.resolve(name), name, true, output));
                        if (name.equals(BEFORE_PUBLICATION)) {
                            index.add(write(library.resolve(name), name, false, output));
                        }
                    }
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
                return null;
            });
        }
        // Last, so an incomplete run leaves no usable library.
        Files.write(output.resolve(ProtosPreparedCodeLibrary.INDEX), index);
        System.out.println("Prepared code written for " + names.size() + " sources");
    }

    /** The sources with prepared code, relative to {@code library}. */
    static List<String> sourceNames(Path library) throws IOException {
        List<String> names = new ArrayList<>();
        for (String line : Files.readAllLines(library.resolve(INVENTORY))) {
            String path = line.strip();
            if (path.isEmpty()) {
                continue;
            }
            if (!path.startsWith(INVENTORY_PREFIX)) {
                throw new IOException("source outside the library: " + path);
            }
            names.add(path.substring(INVENTORY_PREFIX.length()));
        }
        if (!names.contains(CORE_HOST_PATHS)) {
            names.add(CORE_HOST_PATHS);
        }
        return names;
    }

    private static String write(
            Path file, String name, boolean afterStandardPublication, Path output)
            throws IOException {
        Source source =
                Source.newBuilder(ProtosLanguage.ID, Files.readString(file), name).build();
        ProtosBytecodeRootNode entry =
                ProtosLanguageContext.current().languageForRuntime().lowerModule(
                        source, afterStandardPublication);
        String entryName = ProtosPreparedCodeLibrary.entryName(name, afterStandardPublication);
        Path target = output.resolve(ProtosPreparedCodeLibrary.resourceName(entryName));
        Files.createDirectories(target.getParent());
        Files.write(target, ProtosPreparedCode.capture(entry, source));
        return ProtosPreparedCodeLibrary.indexLine(source, entryName, afterStandardPublication);
    }
}
