package io.github.superl3.puckbridge;

import java.util.Base64;

/** Strict envelope. Secure selected-bond RFCOMM transports credentials; AUH4 authenticates later. */
public final class Provisioning {
    public final String kind;
    public final String payload;
    private Provisioning(String kind,String payload){this.kind=kind;this.payload=payload;}
    public String code(){return "N1|"+kind+"|"+payload;}
    public static String wifi(String profile){return parse("N1|WIFI|"+profile).code();}
    public static String auth(String code){return parse("N1|AUTH|"+code).code();}
    public static String saved(){return "N1|SAVED|";}
    public static Provisioning parse(String value){
        if(value==null||value.length()>200)throw new IllegalArgumentException("Invalid N envelope");
        String[] parts=value.split("\\|",-1);
        if(parts.length!=3||!parts[0].equals("N1"))throw new IllegalArgumentException("Invalid N envelope");
        if(parts[1].equals("WIFI")){
            PairingProfile p=PairingProfile.parse(parts[2]);
            if(!p.modern()||!p.code().equals(parts[2]))throw new IllegalArgumentException("Invalid Wi-Fi profile");
        }else if(parts[1].equals("AUTH")){
            String a=parts[2];
            if(a.length()!=90||!a.startsWith("AH1-"))throw new IllegalArgumentException("Invalid auth");
            byte[] bytes=Base64.getUrlDecoder().decode(a.substring(4));
            try{
                if(bytes.length!=64||!Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).equals(a.substring(4)))
                    throw new IllegalArgumentException("Invalid auth");
            }finally{java.util.Arrays.fill(bytes,(byte)0);}
        }else if(!parts[1].equals("SAVED")||!parts[2].isEmpty())throw new IllegalArgumentException("Unknown N kind");
        return new Provisioning(parts[1],parts[2]);
    }
    public static Provisioning expect(String value,boolean phone,boolean saved){
        Provisioning p=parse(value);
        if(phone ? !p.kind.equals(saved?"SAVED":"AUTH") : !p.kind.equals("WIFI"))
            throw new IllegalArgumentException("Pairing state mismatch");
        return p;
    }
    @Override public String toString(){return "Provisioning(redacted)";}
}
