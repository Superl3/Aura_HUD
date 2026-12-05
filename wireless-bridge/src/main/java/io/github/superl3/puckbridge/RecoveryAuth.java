package io.github.superl3.puckbridge;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Domain-separated challenge/response. No credentials, addresses or payload on the wire. */
final class RecoveryAuth {
    static final int MAGIC=0x4e525031, NONCE=32, MAC=32;
    static byte[] client(String token,byte[] server,byte[] client){
        return proof(token,(byte)1,server,client,(byte)0);
    }
    static byte[] server(String token,byte[] server,byte[] client,boolean ready){
        return proof(token,(byte)2,server,client,(byte)(ready?1:0));
    }
    private static byte[] proof(String token,byte direction,byte[] server,byte[] client,byte state){
        if(token==null||!token.matches("[0-9a-f]{48}")||server.length!=NONCE||client.length!=NONCE)
            throw new IllegalArgumentException("Invalid recovery proof input");
        try{
            Mac mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(token.getBytes(StandardCharsets.US_ASCII),"HmacSHA256"));
            mac.update("AuraHUD/PB3/recovery/v1".getBytes(StandardCharsets.US_ASCII));
            mac.update(direction);mac.update(server);mac.update(client);mac.update(state);
            return mac.doFinal();
        }catch(GeneralSecurityException e){throw new IllegalStateException("Recovery HMAC unavailable",e);}
    }
    static boolean matches(byte[] expected,byte[] actual){return MessageDigest.isEqual(expected,actual);}
}
