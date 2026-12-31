package io.github.titaniumlock;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Passcode hashing and the wrong-attempt delay rules. No Android dependencies, so it runs in tests. */
final class Passcode {
    static final int MIN_LENGTH = 6;
    static final int ITERATIONS = 210_000;
    private static final int FREE_ATTEMPTS = 5;
    private static final long FIRST_DELAY_MS = 30_000;
    private static final long MAX_DELAY_MS = 3_600_000;

    private Passcode() {}

    /** Returns "iterations:salt:hash". */
    static String hash(char[] passcode) throws GeneralSecurityException {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        Base64.Encoder b64 = Base64.getEncoder();
        return ITERATIONS
                + ":" + b64.encodeToString(salt)
                + ":" + b64.encodeToString(derive(passcode, salt, ITERATIONS));
    }

    /** Anything malformed counts as a wrong passcode, so damaged settings never unlock. */
    static boolean matches(char[] passcode, String stored) {
        try {
            String[] parts = stored.split(":");
            byte[] expected = Base64.getDecoder().decode(parts[2]);
            if (expected.length != 32) return false;
            byte[] salt = Base64.getDecoder().decode(parts[1]);
            return MessageDigest.isEqual(
                    expected, derive(passcode, salt, Integer.parseInt(parts[0])));
        } catch (GeneralSecurityException | RuntimeException e) {
            return false;
        }
    }

    /** How long to wait after this many wrong attempts in a row: 30s, 1m, 2m ... up to an hour. */
    static long delayAfter(int failures) {
        if (failures < FREE_ATTEMPTS) return 0;
        int doublings = Math.min(failures - FREE_ATTEMPTS, 10);
        return Math.min(FIRST_DELAY_MS << doublings, MAX_DELAY_MS);
    }

    private static byte[] derive(char[] passcode, byte[] salt, int iterations)
            throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(passcode, salt, iterations, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec)
                    .getEncoded();
        } finally {
            spec.clearPassword();
        }
    }
}
