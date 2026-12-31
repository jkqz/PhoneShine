package phoneshine.core;

import java.util.Arrays;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

public final class Crypto {
    public static final int CODE_LEN = 12;

    /** Upper case, no dashes or spaces. Returns null unless it can be a pairing code. */
    public static String cleanCode(String s) {
        String c = s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        return c.matches("[A-HJKMNP-TV-Z2-9]{" + CODE_LEN + "}") ? c : null;
    }

    public static byte[] psk(String cleanCode) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(cleanCode.toCharArray(), "PhoneShine pairing v1".getBytes("US-ASCII"), 20000, 256);
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
    }

    static byte[] mac(byte[] key, byte[] data, int len) throws Exception {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(key, "HmacSHA256"));
        m.update(data, 0, len);
        return m.doFinal();
    }

    static byte[] sessionKey(byte[] psk, String label, byte[] nc, byte[] nh) throws Exception {
        byte[] b = Arrays.copyOf(label.getBytes("US-ASCII"), 40);
        System.arraycopy(nc, 0, b, 8, 16);
        System.arraycopy(nh, 0, b, 24, 16);
        return mac(psk, b, 40);
    }

    /** One direction of a session. Packet: 'S', u64 counter, ciphertext, 16 byte tag. */
    static final class Box {
        private static String name = "ChaCha20/Poly1305/NoPadding"; // Android's name
        private final SecretKeySpec key;
        private final Cipher cipher;
        private long counter;

        Box(byte[] k) throws Exception {
            key = new SecretKeySpec(k, "ChaCha20");
            Cipher c;
            try { c = Cipher.getInstance(name); }
            catch (java.security.GeneralSecurityException e) { c = Cipher.getInstance(name = "ChaCha20-Poly1305"); }
            cipher = c;
        }

        private void init(int mode, byte[] head) throws Exception {
            byte[] nonce = new byte[12];
            System.arraycopy(head, 1, nonce, 4, 8);
            cipher.init(mode, key, new IvParameterSpec(nonce));
            cipher.updateAAD(head, 0, 9);
        }

        synchronized byte[] seal(byte[] m, int n) throws Exception {
            byte[] out = new byte[9 + n + 16];
            out[0] = 'S';
            Wire.w64(out, 1, ++counter);
            init(Cipher.ENCRYPT_MODE, out);
            cipher.doFinal(m, 0, n, out, 9);
            return out;
        }

        /** Null if the packet is not genuine. */
        byte[] open(byte[] p, int n) {
            if (n < 26 || p[0] != 'S') return null;
            try {
                init(Cipher.DECRYPT_MODE, p);
                return cipher.doFinal(p, 9, n - 9);
            } catch (Exception e) {
                return null;
            }
        }
    }
}
