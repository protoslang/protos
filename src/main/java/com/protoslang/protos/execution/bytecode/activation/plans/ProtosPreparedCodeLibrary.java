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

import com.oracle.truffle.api.source.Source;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import org.graalvm.nativeimage.ImageInfo;

/**
 * The prepared code the build wrote into this application. A source is found by its exact
 * content, so the library works wherever the Core directory is, and a changed source is compiled
 * as usual. A native image holds all the bytes; elsewhere each one is read when first needed.
 */
final class ProtosPreparedCodeLibrary {
    /** Resource directory of the prepared code, laid out like the library directory. */
    static final String RESOURCE_ROOT = "META-INF/protos/prepared/";
    static final String INDEX = RESOURCE_ROOT + "index";

    private static final String CLASSES = "com/protoslang/protos";

    private static final ProtosPreparedCodeLibrary INSTANCE = open();

    /* By source length, so an unrelated source is rarely hashed; then by content and phase. */
    private final Map<Integer, Map<String, String>> names = new HashMap<>();
    private final Map<String, byte[]> contents = new ConcurrentHashMap<>();
    private String buildIdentity;

    private ProtosPreparedCodeLibrary() {}

    /**
     * The prepared code of {@code source} for the given publication phase of the standard Object,
     * or null when the build wrote none for its content.
     */
    static ProtosPreparedCode find(Source source, boolean afterStandardPublication) {
        Map<String, String> candidates = INSTANCE.names.get(source.getLength());
        if (candidates == null) {
            return null;
        }
        byte[] digest = ProtosPreparedCode.contentDigest(source);
        String name = candidates.get(key(digest, afterStandardPublication));
        return name == null
                ? null
                : ProtosPreparedCode.read(
                        INSTANCE.contents.computeIfAbsent(name, ProtosPreparedCodeLibrary::load),
                        source,
                        digest);
    }

    /**
     * Whether {@code characters} are exactly the distributed {@code Object.protos}, the only
     * source prepared for the time before the standard Object is published.
     */
    static boolean isStandardObject(String characters) {
        Map<String, String> candidates = INSTANCE.names.get(characters.length());
        if (candidates == null) {
            return false;
        }
        Source source = Source.newBuilder(ProtosLanguage.ID, characters, "Object.protos").build();
        return candidates.containsKey(key(ProtosPreparedCode.contentDigest(source), false));
    }

    /**
     * Identifies everything that decides the prepared code of a source: the compiled classes, the
     * Truffle version and the library sources, which include the parser. Null when the
     * application has no usable prepared code.
     */
    static String buildIdentityOrNull() {
        return INSTANCE.buildIdentity;
    }

    /** Names the prepared code of a source for one publication phase. */
    static String entryName(String sourceName, boolean afterStandardPublication) {
        return afterStandardPublication ? sourceName : sourceName + ".unpublished";
    }

    static String resourceName(String entryName) {
        return RESOURCE_ROOT + entryName + ".bin";
    }

    /** The index line of the prepared code of {@code source} for one publication phase. */
    static String indexLine(Source source, String entryName, boolean afterStandardPublication) {
        return source.getLength()
                + " " + key(ProtosPreparedCode.contentDigest(source), afterStandardPublication)
                + " " + entryName;
    }

    private static String key(byte[] digest, boolean afterStandardPublication) {
        return HexFormat.of().formatHex(digest) + (afterStandardPublication ? "" : "-unpublished");
    }

    /** Identifies the compiled classes below {@code directory} by name and content. */
    static String classesFingerprint(Path directory) throws IOException {
        CRC32 fingerprint = new CRC32();
        List<Path> files;
        try (Stream<Path> tree = Files.walk(directory.resolve(CLASSES))) {
            files = tree.filter(file -> file.toString().endsWith(".class")).sorted().toList();
        }
        for (Path file : files) {
            fingerprint.update(
                    directory.relativize(file).toString().getBytes(StandardCharsets.UTF_8));
            fingerprint.update(Files.readAllBytes(file));
        }
        return Long.toHexString(fingerprint.getValue());
    }

    private static ProtosPreparedCodeLibrary open() {
        ProtosPreparedCodeLibrary library = new ProtosPreparedCodeLibrary();
        URL index = ProtosPreparedCodeLibrary.class.getClassLoader().getResource(INDEX);
        if (index == null) {
            if (ImageInfo.inImageBuildtimeCode()) {
                throw new IllegalStateException("the application has no prepared code");
            }
            return library;
        }
        try (InputStream input = index.openStream()) {
            byte[] content = input.readAllBytes();
            Iterator<String> lines =
                    new String(content, StandardCharsets.UTF_8).lines().iterator();
            String fingerprint = lines.next();
            if (!ImageInfo.inImageBuildtimeCode() && !belongsToClasses(index, fingerprint)) {
                return library;
            }
            // The Truffle version is only part of the identity.
            lines.next();
            library.buildIdentity =
                    HexFormat.of().formatHex(ProtosPreparedCode.sha256().digest(content));
            while (lines.hasNext()) {
                String[] fields = lines.next().split(" ", 3);
                library.names
                        .computeIfAbsent(Integer.valueOf(fields[0]), length -> new HashMap<>())
                        .put(fields[1], fields[2]);
                if (ImageInfo.inImageBuildtimeCode()) {
                    library.contents.put(fields[2], load(fields[2]));
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return library;
    }

    /*
     * An archive is written once, with the prepared code of its classes. The classes of a plain
     * directory can be compiled again without the build step that prepares the code.
     */
    private static boolean belongsToClasses(URL index, String fingerprint) throws IOException {
        if (!"file".equals(index.getProtocol())) {
            return true;
        }
        try {
            Path directory = Path.of(new URI(index.toString()));
            for (int depth = Path.of(INDEX).getNameCount(); depth > 0; depth--) {
                directory = directory.getParent();
            }
            return classesFingerprint(directory).equals(fingerprint);
        } catch (URISyntaxException invalid) {
            throw new IOException(invalid);
        }
    }

    private static byte[] load(String name) {
        try (InputStream resource = ProtosPreparedCodeLibrary.class.getClassLoader()
                .getResourceAsStream(resourceName(name))) {
            if (resource == null) {
                throw new IllegalStateException("missing prepared code of " + name);
            }
            return resource.readAllBytes();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
