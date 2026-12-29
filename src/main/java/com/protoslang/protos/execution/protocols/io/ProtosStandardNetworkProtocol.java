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
import com.protoslang.protos.runtime.ProtosFutureValue;
import com.protoslang.protos.runtime.io.ProtosHostIpEndpoint;
import com.protoslang.protos.runtime.ProtosNetworkCapabilityValue;
import com.protoslang.protos.runtime.io.ProtosNetworkConnectFlow;
import com.protoslang.protos.runtime.io.ProtosNetworkListenFlow;
import com.protoslang.protos.runtime.ProtosNullValue;
import com.protoslang.protos.runtime.ProtosNumericValueSupport;
import com.protoslang.protos.runtime.ProtosObjectValue;
import com.protoslang.protos.runtime.ProtosPrelude;
import com.protoslang.protos.runtime.ProtosSignalException;
import com.protoslang.protos.runtime.io.ProtosTcpConnectionValue;
import com.protoslang.protos.runtime.io.ProtosTcpListenerFlow;
import com.protoslang.protos.runtime.io.ProtosTcpListenerValue;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Objects;

/** D047/PLAT002/PLAT003 standard Network acquisition bridge. */
public final class ProtosStandardNetworkProtocol {
    private static final Set<String> LISTEN_REQUEST_SLOTS = Set.of("ipVersion", "address", "port");

    /** Private bootstrap-local anchor of the Core Network listen bridge (D241-B). */
    public static final String LISTEN_BRIDGE_SLOT = "_coreNetworkListenBridge";

    private ProtosStandardNetworkProtocol() {}

    public static void install(ProtosObjectValue prototype) {
        Objects.requireNonNull(prototype, "prototype");
        if (prototype.parent().orElse(null) != ProtosObjectValue.rootObject()) {
            throw new IllegalArgumentException(
                    "standard Network prototype must delegate directly to Object");
        }
        Map<String, Object> slots = prototype.localSlotsSnapshot();
        if (!prototype.isOpen() || !slots.keySet().equals(Set.of("listenTcp"))) {
            throw new IllegalStateException(
                    "standard Network prototype must be open and declare only source listenTcp");
        }
        // D241-B: listenTcp is the source-backed Closure declared by Network.protos.
        if (!(slots.get("listenTcp") instanceof ProtosClosureValue listen)
                || !listen.hasSourceDefinitionForRuntime()
                || listen.executionPlan().isEmpty()
                || listen.nativeBody().isPresent()) {
            throw new IllegalStateException(
                    "standard Network.listenTcp must be a source-backed Closure");
        }

        prototype.createLocalSlot(
                "connectTcp",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_NETWORK_PROTOCOL_CONNECT_TCP,
                        ProtosStandardNetworkProtocol::connectTcp));
    }

    /**
     * Creates the frozen private Core Network listen bridge (D241-B).
     *
     * <p>The bridge is a bootstrap-local lexical anchor of the source-backed {@code listenTcp},
     * never a Prelude binding, module member or Network slot. Its single internal operation
     * {@code listen(receiver, request)} applies the complete listen admission to the explicit
     * authority receiver and signals an ordinary Error for any other receiver. A {@code null}
     * request denotes an inadmissible call and answers a failed Future of InvalidIOArgument without
     * backend effects.
     */
    public static ProtosObjectValue createListenBridge() {
        ProtosObjectValue bridge = new ProtosObjectValue(ProtosObjectValue.rootObject());
        bridge.createLocalSlot(
                "listen",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_NETWORK_PROTOCOL_LISTEN,
                        (activation, supplied) -> {
                            if (activation.receiver() != bridge || supplied.size() != 2) {
                                return failedFuture(
                                        activation,
                                        ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
                            }
                            return listenTcp(activation, supplied.get(0), supplied.get(1));
                        }));
        return bridge.freeze();
    }

    private static ProtosFutureValue connectTcp(
            ProtosActivation activation, List<?> supplied) {
        ProtosPrelude prelude = activation.prelude().orElseThrow();
        ProtosObjectValue prototype = prelude.networkPrototype();

        if (!(activation.receiver() instanceof ProtosNetworkCapabilityValue network)
                || network.representedDelegationParent(prelude) != prototype) {
            throw invalidReceiver(activation);
        }
        if (supplied.size() != 1) {
            return failedFuture(
                    activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
        }

        Object endpointValue = supplied.get(0);
        if (!(endpointValue instanceof ProtosObjectValue endpoint)
                || !ProtosStandardIpEndpointProtocol.recognizesValue(
                        endpoint,
                        prelude.ipEndpointPrototypeForRuntime(),
                        prelude.ipAddressPrototypeForRuntime())) {
            return failedFuture(
                    activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
        }

        // Canonical recognition has completed before any host acquisition.
        ProtosHostIpEndpoint hostEndpoint;
        try {
            ProtosObjectValue address =
                    (ProtosObjectValue) endpoint.readLocalSlot("address").orElseThrow();
            int version = boundedFieldOrInvalid(
                    address.readLocalSlot("version").orElseThrow());
            int port = boundedFieldOrInvalid(
                    endpoint.readLocalSlot("port").orElseThrow());
            byte[] octets = ProtosNumericValueSupport.unsignedBigEndianOrNull(
                    address.readLocalSlot("bits").orElseThrow(),
                    version == 4 ? 4 : 16);
            hostEndpoint = new ProtosHostIpEndpoint(version, octets, port);
        } catch (RuntimeException invalid) {
            return failedFuture(
                    activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
        }

        Object target = network.authorityTargetForRuntime();
        if (!(target instanceof ProtosNetworkConnectFlow.Backend backend)) {
            return failedFuture(activation, ProtosCoreErrors.StandardError.I_O_ERROR);
        }

        ProtosNetworkConnectFlow flow =
                new ProtosNetworkConnectFlow(
                        network,
                        activation,
                        backend,
                        (materializationActivation,
                                        requestedEndpoint,
                                        resourceState,
                                        localEndpoint,
                                        connectionBackend) ->
                                materializeConnection(
                                        prelude,
                                        materializationActivation,
                                        requestedEndpoint,
                                        resourceState,
                                        localEndpoint,
                                        connectionBackend));
        return flow.connect(activation, endpoint, hostEndpoint);
    }

    /** An object that only delegates to a Network is no receiver of its operations. */
    private static ProtosSignalException invalidReceiver(ProtosActivation activation) {
        return new ProtosSignalException(ProtosCoreErrors.newError(activation));
    }

    private record ListenRequestSlots(
            Object ipVersion,
            Object address,
            Object port) {}

    @com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
    private static ListenRequestSlots captureListenRequestSlotsForHost(
            ProtosObjectValue request) {
        Map<String, Object> slots = request.localSlotsSnapshot();
        if (slots.size() != 3 || !slots.keySet().equals(LISTEN_REQUEST_SLOTS)) {
            return null;
        }
        return new ListenRequestSlots(
                slots.get("ipVersion"),
                slots.get("address"),
                slots.get("port"));
    }

    private static ProtosFutureValue listenTcp(
            ProtosActivation activation, Object receiverCandidate, Object requestCandidate) {
        ProtosPrelude prelude = activation.prelude().orElseThrow();
        ProtosObjectValue prototype = prelude.networkPrototype();
        if (!(receiverCandidate instanceof ProtosNetworkCapabilityValue network)
                || network.representedDelegationParent(prelude) != prototype) {
            throw invalidReceiver(activation);
        }
        if (!(requestCandidate instanceof ProtosObjectValue request)) {
            return failedFuture(activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
        }

        ListenRequestSlots slots = captureListenRequestSlotsForHost(request);
        if (slots == null) {
            return failedFuture(activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
        }

        int ipVersion = boundedFieldOrInvalid(slots.ipVersion());
        if (ipVersion != 4 && ipVersion != 6) {
            return failedFuture(activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
        }

        byte[] addressConstraint = null;
        Object addressValue = slots.address();
        if (addressValue != ProtosNullValue.INSTANCE) {
            if (!(addressValue instanceof ProtosObjectValue address)
                    || !ProtosStandardIpAddressProtocol.recognizesValue(
                            address, prelude.ipAddressPrototypeForRuntime())) {
                return failedFuture(activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
            }
            if (boundedFieldOrInvalid(address.readLocalSlot("version").orElse(null)) != ipVersion) {
                return failedFuture(activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
            }
            addressConstraint = ProtosNumericValueSupport.unsignedBigEndianOrNull(
                    address.readLocalSlot("bits").orElse(null),
                    ipVersion == 4 ? 4 : 16);
            if (addressConstraint == null) {
                return failedFuture(activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
            }
        }

        Integer portConstraint = null;
        Object portValue = slots.port();
        if (portValue != ProtosNullValue.INSTANCE) {
            int port = boundedFieldOrInvalid(portValue);
            if (port < 1 || port > 65535) {
                return failedFuture(activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT);
            }
            portConstraint = port;
        }

        ProtosNetworkListenFlow.ListenRequest captured =
                new ProtosNetworkListenFlow.ListenRequest(ipVersion, addressConstraint, portConstraint);
        Object target = network.authorityTargetForRuntime();
        if (!(target instanceof ProtosNetworkListenFlow.Backend backend)) {
            return failedFuture(activation, ProtosCoreErrors.StandardError.I_O_ERROR);
        }
        ProtosNetworkListenFlow flow =
                new ProtosNetworkListenFlow(network, activation, backend, ProtosStandardNetworkProtocol::materializeListener);
        return flow.listen(activation, captured);
    }

    /*
     * The exact value of a bounded listen-request field, read once. Every admitted field domain
     * (version 4 or 6, port 1..65535) excludes -1, so -1 stands for any non-Integer or any Integer
     * outside the int range, including a large Integer; nothing is truncated.
     */
    private static int boundedFieldOrInvalid(Object value) {
        return ProtosNumericValueSupport.isIntegerInIntRange(value)
                ? ProtosNumericValueSupport.exactInt(value)
                : -1;
    }

    private static ProtosTcpListenerValue materializeListener(
            ProtosActivation activation,
            ProtosNetworkListenFlow.ListenRequest request,
            Object resourceState,
            int localPort,
            ProtosTcpListenerFlow.Backend listenerBackend) {
        if (request.portConstraint() != null
                && (request.portConstraint() != localPort)) {
            throw new IllegalArgumentException("backend listener port does not match fixed listen request");
        }
        ProtosPrelude prelude = activation.prelude().orElseThrow();
        return new ProtosTcpListenerValue(
                prelude,
                resourceState,
                activation,
                listenerBackend,
                localPort,
                ProtosStandardTcpListenerProtocol::materializeAcceptedConnection);
    }

    /**
     * Private Actor-local projection of the source-backed canonical endpoint shape.
     * Host/poller callbacks must never invoke this method.
     */
    static ProtosObjectValue materializeHostEndpoint(
            ProtosPrelude prelude, ProtosHostIpEndpoint descriptor) {
        Objects.requireNonNull(prelude, "prelude");
        Objects.requireNonNull(descriptor, "descriptor");

        ProtosObjectValue address =
                new ProtosObjectValue(prelude.ipAddressPrototypeForRuntime());
        address.createLocalSlot(
                "version", ProtosNumericValueSupport.integer(descriptor.version()));
        address.createLocalSlot(
                "bits", ProtosNumericValueSupport.integerFromUnsignedBigEndian(
                        descriptor.octets(), prelude));
        address.freeze();

        ProtosObjectValue endpoint =
                new ProtosObjectValue(prelude.ipEndpointPrototypeForRuntime());
        endpoint.createLocalSlot("address", address);
        endpoint.createLocalSlot(
                "port", ProtosNumericValueSupport.integer(descriptor.port()));
        endpoint.freeze();

        if (!ProtosStandardIpEndpointProtocol.recognizesValue(
                endpoint,
                prelude.ipEndpointPrototypeForRuntime(),
                prelude.ipAddressPrototypeForRuntime())) {
            throw new IllegalArgumentException("invalid host endpoint projection");
        }
        return endpoint;
    }

    private static ProtosTcpConnectionValue materializeConnection(
            ProtosPrelude prelude,
            ProtosActivation activation,
            ProtosObjectValue requestedEndpoint,
            Object resourceState,
            ProtosHostIpEndpoint localDescriptor,
            com.protoslang.protos.runtime.ProtosTcpConnectionFlow.Backend connectionBackend) {
        ProtosObjectValue requestedAddress = (ProtosObjectValue)
                requestedEndpoint.readLocalSlot("address").orElseThrow();
        int requestedVersion = boundedFieldOrInvalid(
                requestedAddress.readLocalSlot("version").orElseThrow());
        if (localDescriptor.version() != requestedVersion)
            throw new IllegalArgumentException("local IP version changed");

        ProtosObjectValue localEndpoint = materializeHostEndpoint(
                prelude, localDescriptor);
        return new ProtosTcpConnectionValue(
                prelude,
                resourceState,
                activation,
                connectionBackend,
                localEndpoint,
                requestedEndpoint);
    }

    private static ProtosFutureValue failedFuture(
            ProtosActivation activation, ProtosCoreErrors.StandardError error) {
        ProtosFutureValue future =
                new ProtosFutureValue(
                        activation.prelude().orElseThrow().futurePrototype(),
                        activation.executionDomain());
        future.fail(ProtosCoreErrors.newOccurrence(activation, error));
        return future;
    }
}
