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

import com.protoslang.protos.runtime.ProtosActivation;
import com.protoslang.protos.runtime.ProtosClosureValue;
import com.protoslang.protos.runtime.ProtosCoreErrors;
import com.protoslang.protos.runtime.ProtosNullValue;
import com.protoslang.protos.runtime.ProtosObjectValue;
import com.protoslang.protos.runtime.ProtosPrelude;
import com.protoslang.protos.runtime.ProtosSignalException;
import com.protoslang.protos.runtime.ProtosStringValue;
import com.protoslang.protos.runtime.io.ProtosHostPathsValue;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import java.io.IOException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.List;
import org.graalvm.polyglot.io.FileSystem;

/**
 * Private Core bridge of the source-backed {@code hostPaths} operations.
 *
 * <p>Argument admission and the public result live in HostPaths.protos. This bridge authenticates
 * the capability and lets the host resolve the text: links and {@code ..} in the parent are
 * resolved by the operating system, never by removing text.
 */
final class ProtosHostPathsHostFacility {
    static final String BOOTSTRAP_SLOT = "_coreHostPathsBridge";

    private ProtosHostPathsHostFacility() {}

    static ProtosObjectValue createBridge() {
        ProtosObjectValue bridge = new ProtosObjectValue(ProtosObjectValue.rootObject());
        bridge.createLocalSlot(
                "isHostPaths",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.HOST_PATHS_HOST_FACILITY_IS_HOST_PATHS,
                        (activation, supplied) ->
                                supplied.size() == 1
                                        && supplied.get(0) instanceof ProtosHostPathsValue hostPaths
                                        && hostPaths.locatorForRuntime() != null));
        bridge.createLocalSlot(
                "locate",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.HOST_PATHS_HOST_FACILITY_LOCATE,
                        (activation, supplied) -> {
                            if (activation.receiver() != bridge || supplied.size() != 3) {
                                throw failure(
                                        activation,
                                        ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
                            }
                            return locate(activation, supplied);
                        }));
        bridge.createLocalSlot(
                "resolve",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.HOST_PATHS_HOST_FACILITY_RESOLVE,
                        (activation, supplied) -> {
                            if (activation.receiver() != bridge || supplied.size() != 2) {
                                throw failure(
                                        activation,
                                        ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
                            }
                            return resolve(activation, supplied);
                        }));
        return bridge.freeze();
    }

    /**
     * Installs the operations on a still-empty capability before guest code can reach it. Every
     * located Filesystem belongs to {@code custody}, so revoking it revokes them all.
     */
    static void install(
            ProtosHostPathsValue hostPaths,
            ProtosPrelude prelude,
            ProtosActivation owner,
            Path launchDirectory,
            ProtosOrdinaryTreeFilesystemBackend custody) {
        hostPaths.bindLocatorForRuntime(
                new ProtosHostPathsValue.Locator() {
                    @Override
                    public Object locate(
                            ProtosActivation activation, String text, boolean followLink)
                            throws IOException {
                        requireOwner(activation, owner);
                        Location location = location(custody, launchDirectory, text, followLink);
                        ProtosObjectValue located =
                                new ProtosObjectValue(ProtosObjectValue.rootObject());
                        located.createLocalSlot(
                                "filesystem",
                                ProtosStandardFilesystemProtocol.createCapability(
                                        prelude.bytesPrototypeForRuntime(),
                                        owner,
                                        custody.locatedDirectory(location.directory())));
                        located.createLocalSlot(
                                "name",
                                location.name() == null
                                        ? ProtosNullValue.INSTANCE
                                        : new ProtosStringValue(location.name()));
                        return located.freeze();
                    }

                    @Override
                    public String resolve(ProtosActivation activation, String text)
                            throws IOException {
                        requireOwner(activation, owner);
                        custody.requireOpen();
                        return resolvedText(custody.provider(), launchDirectory, text);
                    }
                });
        hostPaths.createLocalSlot(
                "locate",
                prelude.hostPathsLocateMethodForRuntime().bindMethod(hostPaths, hostPaths));
        hostPaths.createLocalSlot(
                "resolve",
                prelude.hostPathsResolveMethodForRuntime().bindMethod(hostPaths, hostPaths));
    }

    private static void requireOwner(ProtosActivation activation, ProtosActivation owner) {
        if (activation.executionDomain() != owner.executionDomain()) {
            throw new IllegalArgumentException("hostPaths belongs to another Actor");
        }
    }

    @TruffleBoundary
    private static Object locate(ProtosActivation activation, List<?> supplied) {
        if (!(supplied.get(0) instanceof ProtosHostPathsValue hostPaths)
                || !(supplied.get(1) instanceof ProtosStringValue text)
                || !(supplied.get(2) instanceof Boolean followLink)
                || hostPaths.locatorForRuntime() == null) {
            throw failure(activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
        }
        try {
            return hostPaths.locatorForRuntime().locate(activation, text.value(), followLink);
        } catch (IllegalArgumentException | UnsupportedOperationException invalid) {
            throw failure(activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
        } catch (IOException | SecurityException unavailable) {
            throw failure(activation, ProtosCoreErrors.StandardError.I_O_ERROR);
        }
    }

    @TruffleBoundary
    private static Object resolve(ProtosActivation activation, List<?> supplied) {
        if (!(supplied.get(0) instanceof ProtosHostPathsValue hostPaths)
                || !(supplied.get(1) instanceof ProtosStringValue text)
                || hostPaths.locatorForRuntime() == null) {
            throw failure(activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
        }
        try {
            return new ProtosStringValue(
                    hostPaths.locatorForRuntime().resolve(activation, text.value()));
        } catch (IllegalArgumentException | UnsupportedOperationException invalid) {
            throw failure(activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
        } catch (IOException | SecurityException unavailable) {
            throw failure(activation, ProtosCoreErrors.StandardError.I_O_ERROR);
        }
    }

    /** A real host directory and one exact name in it, or {@code null} for the directory itself. */
    private record Location(Path directory, String name) {}

    private static Location location(
            ProtosOrdinaryTreeFilesystemBackend custody,
            Path launchDirectory,
            String text,
            boolean followLink)
            throws IOException {
        FileSystem provider = custody.provider();
        Path written = provider.parsePath(text);
        requireHostLocation(provider, text, written);
        Path absolute = launchDirectory.resolve(written);
        if (denotesDirectory(provider, text, written)) {
            return new Location(provider.toRealPath(absolute), null);
        }
        Path parent = provider.toRealPath(absolute.getParent());
        Path entry = parent.resolve(written.getFileName());
        if (followLink && isLink(provider, entry)) {
            Path target = provider.toRealPath(entry);
            return target.getFileName() == null
                    ? new Location(target, null)
                    : new Location(target.getParent(), target.getFileName().toString());
        }
        return new Location(parent, written.getFileName().toString());
    }

    private static String resolvedText(FileSystem provider, Path launchDirectory, String text)
            throws IOException {
        Path written = provider.parsePath(text);
        requireHostLocation(provider, text, written);
        Path resolved = realPath(provider, launchDirectory.resolve(written));
        if (denotesDirectory(provider, text, written)
                && Boolean.FALSE.equals(attribute(provider, resolved, "isDirectory"))) {
            throw new NotDirectoryException(text);
        }
        String answer = resolved.toString();
        if (!provider.parsePath(answer).equals(resolved)) {
            throw new IllegalArgumentException("resolved host path has no exact text");
        }
        return answer;
    }

    /**
     * The real path of an entry whose last components may be missing. The host resolves everything
     * that exists; each missing name is then added to its real parent, after following a link that
     * leads to a missing entry. A loop of links is an error of the host, never a missing entry.
     */
    private static Path realPath(FileSystem provider, Path absolute) throws IOException {
        try {
            return provider.toRealPath(absolute);
        } catch (NoSuchFileException missing) {
            Path name = absolute.getFileName();
            if (name == null) {
                throw missing;
            }
            if (name.toString().equals("..")) {
                throw new IllegalArgumentException("host path leaves a missing directory");
            }
            Path parent = realPath(provider, absolute.getParent());
            if (name.toString().equals(".")) {
                return parent;
            }
            Path entry = parent.resolve(name);
            return isLink(provider, entry)
                    ? realPath(provider, parent.resolve(provider.readSymbolicLink(entry)))
                    : entry;
        }
    }

    /**
     * Rejects text whose meaning depends on hidden host state or that names a device: a drive or
     * root without the other, a device-namespace prefix, and any component that the ordinary
     * provider does not accept as one exact name.
     */
    private static void requireHostLocation(FileSystem provider, String text, Path written) {
        if (written.getRoot() != null && !written.isAbsolute()) {
            throw new IllegalArgumentException("host path is relative to a drive or root");
        }
        if (text.length() > 2
                && provider.getSeparator().equals("\\")
                && isSeparator(provider, text.charAt(0))
                && isSeparator(provider, text.charAt(1))
                && (text.charAt(2) == '?' || text.charAt(2) == '.')) {
            throw new IllegalArgumentException("host path uses a device namespace");
        }
        for (Path component : written) {
            String name = component.toString();
            if (!name.equals(".")
                    && !name.equals("..")
                    && !ProtosOrdinaryTreeFilesystemBackend.ordinaryNativeComponent(
                            provider, name)) {
                throw new IllegalArgumentException("host path has an invalid component");
            }
        }
    }

    /** Whether the text has no final name: a root, {@code .}, {@code ..} or a final separator. */
    private static boolean denotesDirectory(FileSystem provider, String text, Path written) {
        Path last = written.getFileName();
        return last == null
                || last.toString().equals(".")
                || last.toString().equals("..")
                || isSeparator(provider, text.charAt(text.length() - 1));
    }

    private static boolean isSeparator(FileSystem provider, char character) {
        return character == '/' || provider.getSeparator().equals(String.valueOf(character));
    }

    private static boolean isLink(FileSystem provider, Path entry) throws IOException {
        return Boolean.TRUE.equals(attribute(provider, entry, "isSymbolicLink"));
    }

    /** One basic attribute of the exact entry, or {@code null} when the entry is absent. */
    private static Object attribute(FileSystem provider, Path entry, String name)
            throws IOException {
        try {
            return provider.readAttributes(entry, "basic:" + name, LinkOption.NOFOLLOW_LINKS)
                    .get(name);
        } catch (NoSuchFileException absent) {
            return null;
        }
    }

    private static ProtosSignalException failure(
            ProtosActivation activation, ProtosCoreErrors.StandardError category) {
        return new ProtosSignalException(ProtosCoreErrors.newOccurrence(activation, category));
    }
}
