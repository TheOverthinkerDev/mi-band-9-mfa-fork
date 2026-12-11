package ovtk.bandotp;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * The app's own lock: a PIN, and optionally the phone's fingerprint as a shortcut for it.
 * Only a salted, slow hash of the PIN is stored. The lock guards the screen; this app keeps no accounts to protect.
 */
final class AppLock {
    static final int MIN_PIN = 4;
    static final int MAX_PIN = 8;

    private static final int ITERATIONS = 150_000;
    private static final int FAILS_PER_LOCKOUT = 5;
    private static final long LOCKOUT_STEP_MS = 30_000;

    private final SharedPreferences prefs;

    AppLock(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences("app_lock", Context.MODE_PRIVATE);
    }

    static boolean isValidPin(CharSequence pin) {
        if (pin == null || pin.length() < MIN_PIN || pin.length() > MAX_PIN) return false;
        for (int i = 0; i < pin.length(); i++) {
            if (pin.charAt(i) < '0' || pin.charAt(i) > '9') return false;
        }
        return true;
    }

    boolean hasPin() {
        return prefs.contains("hash");
    }

    boolean fingerprintEnabled() {
        return hasPin() && prefs.getBoolean("fingerprint", false);
    }

    void setFingerprintEnabled(boolean enabled) {
        prefs.edit().putBoolean("fingerprint", enabled).apply();
    }

    /** Stores a new PIN. Returns false when the PIN is not valid or hashing is unavailable. */
    boolean setPin(char[] pin) {
        if (!isValidPin(new String(pin))) return false;
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        byte[] hash = hash(pin, salt, ITERATIONS);
        if (hash == null) return false;
        prefs.edit()
                .putString("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
                .putString("hash", Base64.encodeToString(hash, Base64.NO_WRAP))
                .putInt("iterations", ITERATIONS)
                .putInt("fails", 0)
                .putLong("lockUntil", 0)
                .apply();
        return true;
    }

    /** Removes the PIN and with it the fingerprint shortcut. */
    void clear() {
        prefs.edit().clear().apply();
    }

    /** Whole seconds until another PIN try is allowed; 0 when a try is allowed now. */
    int lockSeconds() {
        long left = prefs.getLong("lockUntil", 0) - System.currentTimeMillis();
        if (left <= 0) return 0;
        // A clock set far back must not lock the app for longer than the longest real lockout.
        long longest = LOCKOUT_STEP_MS * Math.max(1, prefs.getInt("fails", 0) / FAILS_PER_LOCKOUT);
        return (int) Math.ceil(Math.min(left, longest) / 1000.0);
    }

    /**
     * Checks a PIN and counts the try: every fifth wrong one starts a wait, 30 s longer each time.
     * Returns false without checking while a wait is running.
     */
    boolean check(char[] pin) {
        if (!hasPin() || lockSeconds() > 0) return false;
        byte[] salt = Base64.decode(prefs.getString("salt", ""), Base64.NO_WRAP);
        byte[] want = Base64.decode(prefs.getString("hash", ""), Base64.NO_WRAP);
        byte[] got = hash(pin, salt, prefs.getInt("iterations", ITERATIONS));
        boolean ok = got != null && MessageDigest.isEqual(got, want);
        if (got != null) Arrays.fill(got, (byte) 0);
        if (ok) {
            onUnlocked();
        } else {
            int fails = prefs.getInt("fails", 0) + 1;
            SharedPreferences.Editor edit = prefs.edit().putInt("fails", fails);
            if (fails % FAILS_PER_LOCKOUT == 0) {
                edit.putLong("lockUntil", System.currentTimeMillis() + LOCKOUT_STEP_MS * (fails / FAILS_PER_LOCKOUT));
            }
            edit.apply();
        }
        return ok;
    }

    /** Resets the wrong-try count after a successful unlock. */
    void onUnlocked() {
        prefs.edit().putInt("fails", 0).putLong("lockUntil", 0).apply();
    }

    private static byte[] hash(char[] pin, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(pin, salt, iterations, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (Exception e) {
            return null;
        } finally {
            spec.clearPassword();
        }
    }
}
