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

package com.protoslang.protos.execution;

import com.protoslang.protos.parser.ast.SurfaceSequence;
import com.oracle.truffle.api.source.Source;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Build step that writes the prepared code of the Standard Library and of the bundled tools as
 * resources of the application. It runs after compilation, because prepared code belongs to the
 * exact classes that wrote it, and it never reads existing prepared code.
 *
 * <p>The Protos frontend itself needs prepared code to run, so this step starts from the
 * {@link ProtosFrontendSeed}. A source whose text the seed holds uses the stored tree. Any other
 * one, new or changed since the seed was written, is recognized by the frontend in the seed.
 */
final class ProtosPreparedCodeGenerator {
    /* Runs before the standard Object is published, and its Closures also run afterwards. */
    private static final String BEFORE_PUBLICATION = "core/Object.protos";

    /* Keeps the names of the tools apart from those of the library. */
    static final String TOOLS = "tools/";

    private final ProtosFrontendSeed seed;
    private final Path library;
    private final Path tools;
    private final Path output;
    private final List<String> index = new ArrayList<>();
    /* Created only when some source is not in the seed. */
    private ProtosCompilerFrontend frontend;
    private int recognized;

    private ProtosPreparedCodeGenerator(
            ProtosFrontendSeed seed, Path library, Path tools, Path output) {
        this.seed = seed;
        this.library = library;
        this.tools = tools;
        this.output = output;
    }

    /**
     * Arguments: the library directory, the classes directory that receives the resources, the
     * seed file and the directory of the bundled tools.
     */
    public static void main(String[] args) throws IOException {
        if (args.length != 4) {
            throw new IllegalArgumentException(
                    "expected <library directory> <classes directory> <seed file> <tools directory>");
        }
        ProtosPreparedCodeGenerator generator = new ProtosPreparedCodeGenerator(
                ProtosFrontendSeed.read(Path.of(args[2])),
                Path.of(args[0]),
                Path.of(args[3]),
                Path.of(args[1]));
        try (ProtosPolyglotExecutionContext context =
                ProtosPolyglotExecutionContext.open(
                        InputStream.nullInputStream(),
                        OutputStream.nullOutputStream(),
                        OutputStream.nullOutputStream())) {
            context.callEntered(() -> {
                try {
                    generator.writeAll();
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
                return null;
            });
        }
    }

    /** The sources with prepared code, relative to {@code directory}. */
    static List<String> sourceNames(Path directory) throws IOException {
        try (Stream<Path> tree = Files.walk(directory)) {
            return tree.filter(file -> file.toString().endsWith(".protos"))
                    .map(file -> directory.relativize(file).toString().replace('\\', '/'))
                    .sorted()
                    .toList();
        }
    }

    private void writeAll() throws IOException {
        List<String> names = sourceNames(library);
        index.add(ProtosPreparedCodeLibrary.classesFingerprint(output));
        index.add(truffleVersion());
        for (String name : names) {
            Source source = Source.newBuilder(
                    ProtosLanguage.ID, Files.readString(library.resolve(name)), name).build();
            SurfaceSequence program = program(source);
            write(source, program, true);
            if (name.equals(BEFORE_PUBLICATION)) {
                write(source, program, false);
            }
        }
        List<String> toolNames = sourceNames(tools);
        for (String name : toolNames) {
            Source source = Source.newBuilder(
                    ProtosLanguage.ID, Files.readString(tools.resolve(name)), TOOLS + name).build();
            write(source, program(source), true);
        }
        // Last, so an incomplete run leaves no usable library.
        Files.write(output.resolve(ProtosPreparedCodeLibrary.INDEX), index);
        System.out.println("Prepared code written for " + (names.size() + toolNames.size()) + " sources, "
                + recognized + " of them not in the frontend seed");
    }

    private static String truffleVersion() throws IOException {
        try (InputStream version =
                Source.class.getResourceAsStream("/META-INF/graalvm/org.graalvm.truffle/version")) {
            if (version == null) {
                throw new IllegalStateException("the Truffle API does not state its version");
            }
            return new String(version.readAllBytes(), StandardCharsets.UTF_8).strip();
        }
    }

    private SurfaceSequence program(Source source) {
        String characters = source.getCharacters().toString();
        SurfaceSequence stored = seed.program(characters);
        if (stored != null) {
            return stored;
        }
        if (frontend == null) {
            frontend = new ProtosCompilerFrontend(
                    ProtosLanguageContext.current(), seed::readPackaged, this::seedProgram);
        }
        recognized++;
        return frontend.recognize(characters);
    }

    private SurfaceSequence seedProgram(Source source) {
        SurfaceSequence stored = seed.program(source.getCharacters().toString());
        if (stored == null) {
            throw new IllegalStateException("the frontend seed does not hold " + source.getName());
        }
        return stored;
    }

    private void write(Source source, SurfaceSequence program, boolean afterStandardPublication)
            throws IOException {
        ProtosBytecodeRootNode entry = ProtosLanguageContext.current().languageForRuntime()
                .lowerModule(source, program, afterStandardPublication);
        String entryName =
                ProtosPreparedCodeLibrary.entryName(source.getName(), afterStandardPublication);
        Path target = output.resolve(ProtosPreparedCodeLibrary.resourceName(entryName));
        Files.createDirectories(target.getParent());
        Files.write(target, ProtosPreparedCode.capture(entry, source));
        index.add(ProtosPreparedCodeLibrary.indexLine(source, entryName, afterStandardPublication));
    }
}
