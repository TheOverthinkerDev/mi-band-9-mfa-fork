package ovtk.bandotp;

import org.json.JSONException;
import org.json.JSONObject;

/** One TOTP account, as the band stores it. */
final class Account {
    final String issuer;
    final String account;
    final String category; // empty = the band's default category
    final String secret; // Base32
    final int digits;
    final int period;
    final String algorithm; // SHA1 or SHA256

    Account(String issuer, String account, String category, String secret, int digits, int period,
            String algorithm) {
        this.issuer = issuer;
        this.account = account;
        this.category = category;
        this.secret = secret;
        this.digits = digits;
        this.period = period;
        this.algorithm = algorithm;
    }

    /** Short display name. Never includes the secret. */
    String label() {
        if (issuer.isEmpty()) return account.isEmpty() ? "Account" : account;
        return account.isEmpty() ? issuer : issuer + " · " + account;
    }

    /** One entry of "configs" in the snapshot the band app reads (band/src/common/scripts/mfaConfig.js). */
    JSONObject toBandJson(int index, long now) throws JSONException {
        return new JSONObject()
                .put("id", "a" + index)
                .put("issuer", issuer.isEmpty() ? "Account" : issuer)
                .put("accountName", account)
                .put("category", category)
                .put("secret", secret)
                .put("digits", digits)
                .put("period", period)
                .put("algorithm", algorithm)
                .put("updatedAt", now);
    }
}
