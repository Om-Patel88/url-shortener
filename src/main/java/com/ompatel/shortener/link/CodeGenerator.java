package com.ompatel.shortener.link;

import java.math.BigInteger;

import com.ompatel.shortener.config.AppProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Turns sequence ids into 7 character base62 codes. The id is multiplied by a
 * constant modulo 62^7 first, which is a bijection as long as the constant is
 * coprime to 62^7. That way consecutive ids give unrelated looking codes but
 * two ids can never map to the same code.
 */
@Component
public class CodeGenerator {

    static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    static final int LENGTH = 7;
    static final long SPACE = 3_521_614_606_208L; // 62^7

    private static final BigInteger BIG_SPACE = BigInteger.valueOf(SPACE);

    private final BigInteger multiplier;
    private final BigInteger inverse;

    @Autowired
    public CodeGenerator(AppProperties props) {
        this(props.codeMultiplier());
    }

    CodeGenerator(long multiplier) {
        if (multiplier <= 1 || multiplier >= SPACE) {
            throw new IllegalArgumentException("app.code-multiplier must be between 2 and 62^7 - 1");
        }
        BigInteger m = BigInteger.valueOf(multiplier);
        // 62^7 = 2^7 * 31^7, so coprime means odd and not divisible by 31
        if (!m.gcd(BIG_SPACE).equals(BigInteger.ONE)) {
            throw new IllegalArgumentException("app.code-multiplier must be odd and not a multiple of 31");
        }
        this.multiplier = m;
        this.inverse = m.modInverse(BIG_SPACE);
    }

    public String encode(long id) {
        if (id < 0 || id >= SPACE) {
            throw new IllegalArgumentException("id out of range: " + id);
        }
        long scrambled = BigInteger.valueOf(id).multiply(multiplier).mod(BIG_SPACE).longValueExact();
        char[] out = new char[LENGTH];
        for (int i = LENGTH - 1; i >= 0; i--) {
            out[i] = ALPHABET.charAt((int) (scrambled % 62));
            scrambled /= 62;
        }
        return new String(out);
    }

    public long decode(String code) {
        if (code.length() != LENGTH) {
            throw new IllegalArgumentException("code must be " + LENGTH + " characters");
        }
        long value = 0;
        for (int i = 0; i < LENGTH; i++) {
            int digit = ALPHABET.indexOf(code.charAt(i));
            if (digit < 0) {
                throw new IllegalArgumentException("not a base62 code: " + code);
            }
            value = value * 62 + digit;
        }
        return BigInteger.valueOf(value).multiply(inverse).mod(BIG_SPACE).longValueExact();
    }
}
