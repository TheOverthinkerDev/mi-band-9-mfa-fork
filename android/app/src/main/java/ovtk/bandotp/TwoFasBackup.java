package ovtk.bandotp;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Reads a backup file exported by 2FAS Auth (Settings > 2FAS Backup > Export).
 *
 * The file is JSON. Without a password the accounts are in "services". With a password they are in
 * "servicesEncrypted" as "ciphertext:salt:iv" (each Base64), AES-256-GCM with a PBKDF2-HMAC-SHA256 key.
 */
final class TwoFasBackup {
    private static final int PBKDF2_ITERATIONS = 10000;
    private static final int KEY_BITS = 256;
    private static final int GCM_TAG_BITS = 128;
    // The band app clamps the period to this range, so anything outside it would show wrong codes.
    private static final int MIN_PERIOD = 15;
    private static final int MAX_PERIOD = 120;

    static final class WrongPasswordException extends Exception {
        WrongPasswordException() {
            super("Wrong password");
        }
    }

    static final class Result {
        final List<Account> accounts = new ArrayList<>();
        /** Human-readable lines for entries the band cannot handle. */
        final List<String> skipped = new ArrayList<>();
    }

    private final JSONObject root;

    TwoFasBackup(String fileText) throws JSONException {
        root = new JSONObject(fileText);
        if (!root.has("services") && !root.has("servicesEncrypted")) {
            throw new JSONException("Not a 2FAS backup file");
        }
    }

    boolean isEncrypted() {
        return !root.optString("servicesEncrypted", "").isEmpty();
    }

    /** @param password ignored for a backup exported without a password */
    Result read(char[] password) throws JSONException, GeneralSecurityException, WrongPasswordException {
        JSONArray services = isEncrypted()
                ? new JSONArray(decrypt(root.getString("servicesEncrypted"), password))
                : root.getJSONArray("services");

        // 2FAS groups become categories on the band.
        Map<String, String> groupNames = new HashMap<>();
        JSONArray groups = root.optJSONArray("groups");
        for (int i = 0; groups != null && i < groups.length(); i++) {
            JSONObject group = groups.optJSONObject(i);
            if (group != null) groupNames.put(group.optString("id"), group.optString("name", "").trim());
        }

        Result result = new Result();
        for (int i = 0; i < services.length(); i++) {
            JSONObject service = services.optJSONObject(i);
            if (service != null) addService(service, groupNames, result);
        }
        return result;
    }

    private static void addService(JSONObject service, Map<String, String> groupNames, Result result) {
        JSONObject otp = service.optJSONObject("otp");
        if (otp == null) otp = new JSONObject();

        String issuer = service.optString("name", "").trim();
        if (issuer.isEmpty()) issuer = otp.optString("issuer", "").trim();
        String account = otp.optString("account", "").trim();
        if (account.isEmpty()) account = otp.optString("label", "").trim();
        String name = issuer.isEmpty() ? (account.isEmpty() ? "Unnamed entry" : account) : issuer;

        String secret = service.optString("secret", "").toUpperCase(Locale.ROOT).replaceAll("[^A-Z2-7]", "");
        if (secret.isEmpty()) {
            result.skipped.add(name + ": no secret");
            return;
        }
        String type = otp.optString("tokenType", "TOTP").toUpperCase(Locale.ROOT);
        if (!type.equals("TOTP")) {
            result.skipped.add(name + ": " + type + " codes are not supported");
            return;
        }
        String algorithm = otp.optString("algorithm", "SHA1").toUpperCase(Locale.ROOT);
        if (!algorithm.equals("SHA1") && !algorithm.equals("SHA256")) {
            result.skipped.add(name + ": " + algorithm + " is not supported");
            return;
        }
        int digits = otp.optInt("digits", 6);
        int period = otp.optInt("period", 30);
        if (digits < 6 || digits > 8 || period < MIN_PERIOD || period > MAX_PERIOD) {
            result.skipped.add(name + ": unusual digits or period");
            return;
        }
        String category = groupNames.get(service.optString("groupId", ""));
        result.accounts.add(new Account(issuer, account, category == null ? "" : category, secret, digits,
                period, algorithm));
    }

    private static String decrypt(String packed, char[] password)
            throws GeneralSecurityException, WrongPasswordException {
        String[] parts = packed.split(":");
        if (parts.length != 3) throw new GeneralSecurityException("Unexpected encrypted backup layout");
        Base64.Decoder b64 = Base64.getDecoder();
        byte[] data = b64.decode(parts[0]);
        byte[] salt = b64.decode(parts[1]);
        byte[] iv = b64.decode(parts[2]);

        PBEKeySpec spec = new PBEKeySpec(password, salt, PBKDF2_ITERATIONS, KEY_BITS);
        byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        spec.clearPassword();

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
        try {
            return new String(cipher.doFinal(data), StandardCharsets.UTF_8);
        } catch (AEADBadTagException e) {
            throw new WrongPasswordException();
        }
    }
}
