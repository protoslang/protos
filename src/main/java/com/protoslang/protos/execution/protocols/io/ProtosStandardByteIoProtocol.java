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

import com.protoslang.protos.runtime.*;
import java.util.List;
import java.util.Objects;

/** Installs standard byte-I/O message surfaces on one receiver. */
public final class ProtosStandardByteIoProtocol {
    private ProtosStandardByteIoProtocol() {}

    /** I014-B sequential ByteReadable/ByteWritable surface. */
    public static ProtosByteIoFlow install(ProtosObjectValue receiver,ProtosObjectValue bytesPrototype,
            ProtosActivation activation,ProtosByteIoFlow.Backend backend){
        Objects.requireNonNull(receiver);Objects.requireNonNull(bytesPrototype);Objects.requireNonNull(activation);Objects.requireNonNull(backend);
        ensureAbsent(receiver,"read","write");
        ProtosByteIoFlow flow=new ProtosByteIoFlow(receiver,bytesPrototype,activation,backend);
        installTransfer(receiver,flow);
        installDirectionalShutdown(receiver,flow,backend);
        return flow;
    }

    /**
     * I014-C positioned byte-I/O surface. Capabilities are explicit: callers
     * choose this installer only for a backend that can honestly provide all
     * Flushable/ByteSeekable/ByteSized/Truncatable contracts.
     */
    public static ProtosByteIoFlow installExtended(ProtosObjectValue receiver,ProtosObjectValue bytesPrototype,
            ProtosActivation activation,ProtosByteIoFlow.ExtendedBackend backend){
        Objects.requireNonNull(receiver);Objects.requireNonNull(bytesPrototype);Objects.requireNonNull(activation);Objects.requireNonNull(backend);
        ensureAbsent(receiver,"read","write","flush","position","seek","seekBy","seekToEnd","size","truncate");
        if(backend instanceof ProtosByteIoFlow.SyncBackend)ensureAbsent(receiver,"sync");
        ProtosByteIoFlow flow=new ProtosByteIoFlow(receiver,bytesPrototype,activation,backend);
        installTransfer(receiver,flow);
        installDirectionalShutdown(receiver,flow,backend);
        receiver.createLocalSlot("flush",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_BYTE_IO_PROTOCOL_FLUSH, (a,args)->{requireReceiver(a,receiver);return args.isEmpty()?flow.flush(a):invalid(a);}));
        receiver.createLocalSlot("position",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_BYTE_IO_PROTOCOL_POSITION, (a,args)->{requireReceiver(a,receiver);return args.isEmpty()?flow.position(a):invalid(a);}));
        receiver.createLocalSlot("seek",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_BYTE_IO_PROTOCOL_SEEK, (a,args)->{requireReceiver(a,receiver);return args.size()==1?flow.seek(a,args.get(0)):invalid(a);}));
        receiver.createLocalSlot("seekBy",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_BYTE_IO_PROTOCOL_SEEK_BY, (a,args)->{requireReceiver(a,receiver);return args.size()==1?flow.seekBy(a,args.get(0)):invalid(a);}));
        receiver.createLocalSlot("seekToEnd",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_BYTE_IO_PROTOCOL_SEEK_TO_END, (a,args)->{requireReceiver(a,receiver);return args.isEmpty()?flow.seekToEnd(a):invalid(a);}));
        receiver.createLocalSlot("size",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_BYTE_IO_PROTOCOL_SIZE, (a,args)->{requireReceiver(a,receiver);return args.isEmpty()?flow.size(a):invalid(a);}));
        receiver.createLocalSlot("truncate",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_BYTE_IO_PROTOCOL_TRUNCATE, (a,args)->{requireReceiver(a,receiver);return args.size()==1?flow.truncate(a,args.get(0)):invalid(a);}));
        if(backend instanceof ProtosByteIoFlow.SyncBackend)
            receiver.createLocalSlot("sync",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_BYTE_IO_PROTOCOL_SYNC, (a,args)->{requireReceiver(a,receiver);return args.isEmpty()?flow.sync(a):invalid(a);}));
        return flow;
    }

    private static void installDirectionalShutdown(ProtosObjectValue receiver,ProtosByteIoFlow flow,ProtosByteIoFlow.Backend backend){
        if(backend instanceof ProtosByteIoFlow.ReadShutdownBackend){
            ensureAbsent(receiver,"shutdownRead");
            receiver.createLocalSlot("shutdownRead",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_BYTE_IO_PROTOCOL_SHUTDOWN_READ, (a,args)->{requireReceiver(a,receiver);return args.isEmpty()?flow.shutdownRead(a):invalid(a);}));
        }
        if(backend instanceof ProtosByteIoFlow.WriteShutdownBackend){
            ensureAbsent(receiver,"shutdownWrite");
            receiver.createLocalSlot("shutdownWrite",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_BYTE_IO_PROTOCOL_SHUTDOWN_WRITE, (a,args)->{requireReceiver(a,receiver);return args.isEmpty()?flow.shutdownWrite(a):invalid(a);}));
        }
    }

    private static void installTransfer(ProtosObjectValue receiver,ProtosByteIoFlow flow){
        receiver.createLocalSlot("read",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_BYTE_IO_PROTOCOL_READ, (a,args)->{
            requireReceiver(a,receiver);
            if(args.size()!=1)return invalid(a);
            return flow.read(a,args.get(0));
        }));
        receiver.createLocalSlot("write",ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_BYTE_IO_PROTOCOL_WRITE, (a,args)->{
            requireReceiver(a,receiver);
            if(args.size()!=1)return invalid(a);
            return flow.write(a,args.get(0));
        }));
    }
    private static void ensureAbsent(ProtosObjectValue receiver,String...names){
        for(String name:names)if(receiver.hasLocalSlot(name))
            throw new IllegalStateException("byte I/O receiver already defines "+name);
    }
    /** An object that only delegates to the receiver is no receiver of its operations. */
    private static void requireReceiver(ProtosActivation a,ProtosObjectValue receiver){
        if(a.receiver()!=receiver)throw new ProtosSignalException(ProtosCoreErrors.newError(a));
    }
    private static Object invalid(ProtosActivation a){
        ProtosFutureValue f=new ProtosFutureValue(a.prelude().orElseThrow().futurePrototype(),a.executionDomain());
        f.fail(ProtosCoreErrors.newOccurrence(a,ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT));return f;
    }
}
