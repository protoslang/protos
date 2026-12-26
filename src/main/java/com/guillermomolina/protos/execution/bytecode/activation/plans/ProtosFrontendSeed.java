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

import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.source.SourceSpan;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Library sources that an earlier build already recognized: the text of each one and its Surface
 * tree. The build starts from this file, because the Protos parser must itself be compiled before
 * it can recognize anything. The application never reads it.
 *
 * <p>The stored sources may be older than the library. The parser they contain still recognizes
 * every newer source that uses only syntax it knows.
 *
 * <p>The file is one compressed stream. A Surface record is its class name and its components; a
 * name or text is written once and then referred to by position.
 */
final class ProtosFrontendSeed {
    private static final String FORMAT = "protos-frontend-seed 1";
    private static final String SURFACE_PACKAGE = SurfaceSequence.class.getPackageName() + ".";

    private static final Path PACKAGED_LIBRARY =
            Path.of(ProtosCoreResource.packagedSourceName(""));

    private static final int NULL = 0;
    private static final int RECORD = 1;
    private static final int LIST = 2;
    private static final int EMPTY = 3;
    private static final int PRESENT = 4;
    private static final int TEXT = 5;
    private static final int ENUM = 6;
    private static final int SPAN = 7;
    private static final int FALSE = 8;
    private static final int TRUE = 9;

    /** One library source, named relative to the library directory. */
    record Entry(String characters, SurfaceSequence program) {}

    private final Map<String, Entry> entries;
    private final Map<String, SurfaceSequence> programs = new HashMap<>();

    ProtosFrontendSeed(Map<String, Entry> entries) {
        this.entries = new TreeMap<>(entries);
        for (Entry entry : entries.values()) {
            programs.put(entry.characters(), entry.program());
        }
    }

    /**
     * Writes the seed of a library with the frontend of this build. Arguments: the library
     * directory and the file to write.
     */
    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            throw new IllegalArgumentException("expected <library directory> <seed file>");
        }
        Path library = Path.of(args[0]);
        Map<String, Entry> entries = new TreeMap<>();
        long start = System.nanoTime();
        try (ProtosPolyglotExecutionContext context =
                ProtosPolyglotExecutionContext.open(
                        InputStream.nullInputStream(),
                        OutputStream.nullOutputStream(),
                        OutputStream.nullOutputStream())) {
            for (String name : ProtosPreparedCodeGenerator.sourceNames(library)) {
                String characters = Files.readString(library.resolve(name));
                entries.put(name, new Entry(characters, context.recognizeProgram(characters)));
            }
        }
        long recognized = System.nanoTime();
        Path output = Path.of(args[1]);
        new ProtosFrontendSeed(entries).write(output);
        // Reading it back proves that the file holds exactly these trees.
        if (!read(output).entries.equals(entries)) {
            throw new IllegalStateException("the seed differs from the recognized sources");
        }
        System.out.println("Frontend seed written: " + entries.size() + " sources, "
                + Files.size(output) + " bytes, recognized in "
                + (recognized - start) / 1_000_000 + " ms");
    }

    /** The stored sources in the order of their names. */
    Map<String, Entry> entries() {
        return Collections.unmodifiableMap(entries);
    }

    /** The stored text of a library source, by its packaged name. */
    String readPackaged(Path path) throws IOException {
        Entry entry = entries.get(
                PACKAGED_LIBRARY.relativize(path).toString().replace('\\', '/'));
        if (entry == null) {
            throw new NoSuchFileException(path.toString());
        }
        return entry.characters();
    }

    /** The tree of a source with exactly this text, or null. */
    SurfaceSequence program(String characters) {
        return programs.get(characters);
    }

    void write(Path file) throws IOException {
        // In memory first, so a failure never replaces a usable seed.
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(new GZIPOutputStream(bytes))) {
            Writer writer = new Writer(output);
            writer.text(FORMAT);
            writer.number(entries.size());
            for (Map.Entry<String, Entry> entry : entries.entrySet()) {
                writer.text(entry.getKey());
                writer.text(entry.getValue().characters());
                writer.value(entry.getValue().program());
            }
        }
        Files.write(file, bytes.toByteArray());
    }

    static ProtosFrontendSeed read(Path file) throws IOException {
        try (DataInputStream input =
                new DataInputStream(new GZIPInputStream(Files.newInputStream(file), 1 << 16))) {
            Reader reader = new Reader(input);
            if (!FORMAT.equals(reader.text())) {
                throw new IOException("not a frontend seed of this format: " + file);
            }
            Map<String, Entry> entries = new TreeMap<>();
            for (int remaining = reader.number(); remaining > 0; remaining--) {
                entries.put(
                        reader.text(), new Entry(reader.text(), (SurfaceSequence) reader.value()));
            }
            return new ProtosFrontendSeed(entries);
        } catch (ReflectiveOperationException mismatch) {
            throw new IOException("the frontend seed has other Surface records: " + file, mismatch);
        }
    }

    private static final class Writer {
        private final DataOutputStream output;
        private final Map<String, Integer> texts = new HashMap<>();
        /* Positions are relative to the previous one, so most take one byte. */
        private int position;

        Writer(DataOutputStream output) {
            this.output = output;
        }

        void value(Object value) throws IOException {
            switch (value) {
                case null -> output.writeByte(NULL);
                case SourceSpan span -> {
                    output.writeByte(SPAN);
                    int distance = span.startOffset() - position;
                    number(distance << 1 ^ distance >> 31);
                    number(span.length());
                    position = span.startOffset();
                }
                case String text -> {
                    output.writeByte(TEXT);
                    text(text);
                }
                case Boolean flag -> output.writeByte(flag ? TRUE : FALSE);
                case List<?> elements -> {
                    output.writeByte(LIST);
                    number(elements.size());
                    for (Object element : elements) {
                        value(element);
                    }
                }
                case Optional<?> optional -> {
                    output.writeByte(optional.isPresent() ? PRESENT : EMPTY);
                    if (optional.isPresent()) {
                        value(optional.get());
                    }
                }
                case Enum<?> constant -> {
                    output.writeByte(ENUM);
                    text(surfaceName(constant.getDeclaringClass()));
                    text(constant.name());
                }
                case Record node -> {
                    output.writeByte(RECORD);
                    text(surfaceName(node.getClass()));
                    for (RecordComponent component : node.getClass().getRecordComponents()) {
                        value(component(node, component));
                    }
                }
                default -> throw new IllegalArgumentException(
                        "not a Surface value: " + value.getClass());
            }
        }

        private static Object component(Record node, RecordComponent component) {
            try {
                return component.getAccessor().invoke(node);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalArgumentException("unreadable Surface record", failure);
            }
        }

        private static String surfaceName(Class<?> type) {
            if (!type.getName().startsWith(SURFACE_PACKAGE)) {
                throw new IllegalArgumentException("not a Surface class: " + type);
            }
            return type.getName().substring(SURFACE_PACKAGE.length());
        }

        void text(String text) throws IOException {
            Integer known = texts.putIfAbsent(text, texts.size());
            if (known != null) {
                number(known + 1);
                return;
            }
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            number(0);
            number(bytes.length);
            output.write(bytes);
        }

        /** Seven bits per byte, lowest first; the high bit announces another byte. */
        void number(int number) throws IOException {
            int rest = number;
            while ((rest & ~0x7F) != 0) {
                output.writeByte(rest & 0x7F | 0x80);
                rest >>>= 7;
            }
            output.writeByte(rest);
        }
    }

    private static final class Reader {
        private final DataInputStream input;
        private final List<String> texts = new ArrayList<>();
        private final Map<String, Constructor<?>> constructors = new HashMap<>();
        private int position;

        Reader(DataInputStream input) {
            this.input = input;
        }

        Object value() throws IOException, ReflectiveOperationException {
            int kind = input.readUnsignedByte();
            return switch (kind) {
                case NULL -> null;
                case SPAN -> {
                    int distance = number();
                    position += distance >>> 1 ^ -(distance & 1);
                    yield new SourceSpan(position, position + number());
                }
                case TEXT -> text();
                case FALSE -> false;
                case TRUE -> true;
                case LIST -> {
                    Object[] elements = new Object[number()];
                    for (int index = 0; index < elements.length; index++) {
                        elements[index] = value();
                    }
                    yield List.of(elements);
                }
                case EMPTY -> Optional.empty();
                case PRESENT -> Optional.of(value());
                case ENUM -> constant(Class.forName(SURFACE_PACKAGE + text()), text());
                case RECORD -> {
                    Constructor<?> constructor = constructor(text());
                    Object[] components = new Object[constructor.getParameterCount()];
                    for (int index = 0; index < components.length; index++) {
                        components[index] = value();
                    }
                    yield constructor.newInstance(components);
                }
                default -> throw new IOException("unknown value in the frontend seed: " + kind);
            };
        }

        private static Object constant(Class<?> type, String name)
                throws ReflectiveOperationException {
            for (Object constant : type.getEnumConstants()) {
                if (((Enum<?>) constant).name().equals(name)) {
                    return constant;
                }
            }
            throw new NoSuchFieldException(type.getName() + "." + name);
        }

        private Constructor<?> constructor(String name) throws ReflectiveOperationException {
            Constructor<?> known = constructors.get(name);
            if (known == null) {
                Class<?> type = Class.forName(SURFACE_PACKAGE + name);
                known = type.getDeclaredConstructor(Arrays.stream(type.getRecordComponents())
                        .map(RecordComponent::getType)
                        .toArray(Class<?>[]::new));
                constructors.put(name, known);
            }
            return known;
        }

        String text() throws IOException {
            int known = number();
            if (known != 0) {
                return texts.get(known - 1);
            }
            String text = new String(input.readNBytes(number()), StandardCharsets.UTF_8);
            texts.add(text);
            return text;
        }

        int number() throws IOException {
            int number = 0;
            for (int shift = 0; ; shift += 7) {
                int part = input.readUnsignedByte();
                number |= (part & 0x7F) << shift;
                if (part < 0x80) {
                    return number;
                }
            }
        }
    }
}
