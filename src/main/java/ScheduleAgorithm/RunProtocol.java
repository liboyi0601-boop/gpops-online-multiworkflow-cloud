package ScheduleAgorithm;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.stream.Stream;

/** Content identities and durable writes shared by new experiment entry points. */
public final class RunProtocol {
    private RunProtocol() {}
    private static String sourceHash;

    public static String sourceHash() throws IOException {
        if(sourceHash == null) {
            MessageDigest digest;
            try { digest=MessageDigest.getInstance("SHA-256"); }
            catch(NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
            List<Path> sources=new ArrayList<Path>();
            try(Stream<Path> paths=Files.walk(Paths.get("src"))) {
                paths.filter(p -> p.toString().endsWith(".java")).forEach(sources::add);
            }
            Collections.sort(sources);
            for(Path p:sources) {
                digest.update(p.toString().replace('\\','/').getBytes(StandardCharsets.UTF_8));
                digest.update((byte)0);digest.update(Files.readAllBytes(p));
            }
            StringBuilder hex=new StringBuilder();
            for(byte b:digest.digest())hex.append(String.format("%02x",b));
            sourceHash=hex.toString();
        }
        String claimed=System.getProperty("gpops.sourceHash",sourceHash);
        if(!claimed.equals(sourceHash))throw new IOException("Supplied source hash differs from actual Java source");
        return sourceHash;
    }

    public static void lock(Path directory,Map<String,Object> identity,boolean resume) throws IOException {
        Files.createDirectories(directory);
        Path path=directory.resolve("protocol_lock.json");
        String expected=JsonSupport.toJson(identity);
        if(Files.exists(path)) {
            if(!resume)throw new IOException("Existing output requires explicit --resume: "+directory);
            if(!expected.equals(JsonSupport.readString(path).trim()))
                throw new IOException("Refusing resume: source/protocol/parameters/variant/templates/runtime or grid differs");
        } else {
            if(Files.exists(directory.resolve("algorithm44_long.csv")))throw new IOException("Unsealed legacy results cannot resume");
            writeAtomic(path,expected+"\n");
        }
    }

    public static String sealInput(Path input) throws IOException {
        String hash=WorkloadFingerprint.fromFile(input);
        Path seal=input.resolveSibling(input.getFileName()+".sha256");
        if(Files.exists(seal)) {
            if(!JsonSupport.readString(seal).trim().equals(hash))throw new IOException("Workload checksum mismatch: "+input);
        } else writeAtomic(seal,hash+"\n");
        return hash;
    }

    public static void writeAtomic(Path path,String contents) throws IOException {
        if(path.getParent()!=null)Files.createDirectories(path.getParent());
        Path temporary=Files.createTempFile(path.toAbsolutePath().getParent(),path.getFileName()+"-",".tmp");
        try {
            Files.write(temporary,contents.getBytes(StandardCharsets.UTF_8));
            try { Files.move(temporary,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING); }
            catch(AtomicMoveNotSupportedException e) { Files.move(temporary,path,StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temporary); }
    }
}
