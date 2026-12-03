import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

/**
 * Makes a new Ed25519 key pair for signing tickets (the QR codes).
 *
 *   java backend/tools/TicketKeyGen.java
 *
 * Put the two lines it prints into the server's environment variables (on Render: Environment).
 * Keep the PRIVATE key secret: whoever has it can make valid tickets. The PUBLIC key is safe to share:
 * it can only check tickets. Changing the keys makes every ticket issued before unscannable.
 */
public class TicketKeyGen {
    public static void main(String[] args) throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Base64.Encoder b64 = Base64.getEncoder();
        System.out.println("TICKET_SIGNING_PRIVATE_KEY=" + b64.encodeToString(pair.getPrivate().getEncoded()));
        System.out.println("TICKET_SIGNING_PUBLIC_KEY=" + b64.encodeToString(pair.getPublic().getEncoded()));
    }
}
