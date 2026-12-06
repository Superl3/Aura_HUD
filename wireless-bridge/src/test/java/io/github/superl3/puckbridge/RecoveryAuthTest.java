package io.github.superl3.puckbridge;
import org.junit.Test;
import static org.junit.Assert.*;

public class RecoveryAuthTest {
    private static final String TOKEN="0123456789abcdef0123456789abcdef0123456789abcdef";
    @Test public void readyProofBindsBothChallengesAndState(){
        byte[] a=new byte[32],b=new byte[32];a[0]=1;b[0]=2;
        byte[] proof=RecoveryAuth.server(TOKEN,a,b,true);
        assertTrue(RecoveryAuth.matches(proof,RecoveryAuth.server(TOKEN,a,b,true)));
        assertFalse(RecoveryAuth.matches(proof,RecoveryAuth.server(TOKEN,a,b,false)));
        assertFalse(RecoveryAuth.matches(proof,RecoveryAuth.client(TOKEN,a,b)));
        b[0]=3;assertFalse(RecoveryAuth.matches(proof,RecoveryAuth.server(TOKEN,a,b,true)));
    }
    @Test public void wrongProfileAndReplayedChallengeRejected(){
        byte[] a=new byte[32],b=new byte[32];
        byte[] request=RecoveryAuth.client(TOKEN,a,b);
        assertFalse(RecoveryAuth.matches(request,RecoveryAuth.client("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",a,b)));
        a[0]=1;assertFalse(RecoveryAuth.matches(request,RecoveryAuth.client(TOKEN,a,b)));
    }
    @Test(expected=IllegalArgumentException.class) public void malformedChallengeRejected(){
        RecoveryAuth.client(TOKEN,new byte[31],new byte[32]);
    }
}
