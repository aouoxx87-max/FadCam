package com.fadcam.fadrec.cast;

import static org.junit.Assert.*;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class CastContractTest {
    private static JsonObject fixture(String name) throws Exception {
        for(String path:new String[]{"protocol/cast/v1/"+name,"../protocol/cast/v1/"+name}){
            File f=new File(path);if(f.isFile())return JsonParser.parseString(new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8)).getAsJsonObject();
        }throw new AssertionError("Missing shared v1 fixture");
    }
    private static byte[] bytes(JsonObject v,String k)throws Exception{String hex=v.get(k).getAsString();return PairWire.unhex(hex,hex.length()/2);}
    @Test public void samePairAndBindingTranscript()throws Exception{
        var v=fixture("vectors.json");var pair=new PairWire(bytes(v,"ticket"),bytes(v,"phone"),bytes(v,"mac"),bytes(v,"attempt"));
        assertArrayEquals(bytes(v,"phoneCommit"),pair.commit("phone",bytes(v,"phoneNonce")));assertArrayEquals(bytes(v,"macCommit"),pair.commit("mac",bytes(v,"macNonce")));
        assertEquals(v.get("digits").getAsString(),pair.digits(bytes(v,"pairExporter"),bytes(v,"phoneNonce"),bytes(v,"macNonce")));
        var original=binding(v,true);byte[] key=bytes(v,"mediaExporter");assertArrayEquals(bytes(v,"mediaDigest"),original.digest());
        assertTrue(original.verify(key,true,bytes(v,"mediaDigest"),bytes(v,"phoneProof")));assertTrue(original.verify(key,false,bytes(v,"mediaDigest"),bytes(v,"macProof")));
        assertFalse(original.verify(key,true,bytes(v,"mediaDigest"),bytes(v,"macProof")));assertFalse(binding(v,false).verify(key,true,bytes(v,"mediaDigest"),bytes(v,"phoneProof")));
        v.addProperty("offer",v.get("offer").getAsString()+"\r\n");assertFalse(binding(v,true).verify(key,true,bytes(v,"mediaDigest"),bytes(v,"phoneProof")));
    }
    @Test public void resumeRequiresBothRolesAndFreshTls()throws Exception{
        var v=fixture("resume-vectors.json");String sid=v.get("sid").getAsString();byte[] old=bytes(v,"oldKey"), fresh=bytes(v,"newExporter");
        byte[] ctx=ResumeProof.transcript(sid,7,8,bytes(v,"phone"),bytes(v,"mac"),fresh,bytes(v,"phoneNonce"),bytes(v,"macNonce"),true,25,26);
        for(String role:new String[]{"phone","mac","complete","rotate"})assertArrayEquals(bytes(v,role+"Proof"),ResumeProof.proof(old,ctx,role));
        assertFalse(ResumeProof.verify(old,ctx,"mac",v.get("phoneProof").getAsString()));fresh[0]^=1;
        byte[] other=ResumeProof.transcript(sid,7,8,bytes(v,"phone"),bytes(v,"mac"),fresh,bytes(v,"phoneNonce"),bytes(v,"macNonce"),true,25,26);
        assertFalse(ResumeProof.verify(old,other,"phone",v.get("phoneProof").getAsString()));
    }
    private MediaBinding binding(JsonObject v,boolean save)throws Exception{return new MediaBinding(bytes(v,"session"),1,bytes(v,"phone"),bytes(v,"mac"),PairWire.text(v.get("offer").getAsString()),PairWire.text(v.get("answer").getAsString()),bytes(v,"phoneFingerprint"),bytes(v,"macFingerprint"),v.get("phoneUfrag").getAsString(),v.get("macUfrag").getAsString(),v.get("profile").getAsString(),save);}
    private static Inet4Address addr(int a,int b,int c,int d)throws Exception{return (Inet4Address)InetAddress.getByAddress(new byte[]{(byte)a,(byte)b,(byte)c,(byte)d});}
    @Test public void samePrivateSubnetUnicastOnly()throws Exception{
        var local=addr(10,1,2,3);assertTrue(WifiRoute.onLink(local,addr(10,1,2,4),24));
        for(var bad:new Inet4Address[]{local,addr(10,1,2,0),addr(10,1,2,255),addr(10,1,3,4),addr(127,0,0,1),addr(203,0,113,2),addr(224,0,0,1)})assertFalse(WifiRoute.onLink(local,bad,24));
    }
    @Test public void fitDoesNotStretchOrUpscale(){assertArrayEquals(new int[]{1080,1920},ProjectionOutput.Profile.HD.fit(1440,2560));assertArrayEquals(new int[]{640,360},ProjectionOutput.Profile.HD.fit(640,360));assertEquals(15,ProjectionOutput.Profile.ECONOMY.fps);}
}
