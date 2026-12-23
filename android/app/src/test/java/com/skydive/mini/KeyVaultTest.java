package com.skydive.mini;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class KeyVaultTest {

    @Test
    public void maskedShowsOnlyLastFour() {
        assertEquals("••••wxyz", KeyVault.masked("gsk_123456wxyz"));
        assertEquals("••••", KeyVault.masked("abc"));
        assertEquals("", KeyVault.masked(""));
        assertEquals("", KeyVault.masked(null));
    }

    @Test
    public void legacyFallbackValuesAreNotTrusted() {
        // f1: values used the old reversible mask. They must not decrypt.
        assertTrue(KeyVault.isEncrypted("f1:AAAA"));
        assertEquals("", KeyVault.decrypt("f1:AAAA"));
    }

    @Test
    public void plainLegacyValuesStillRead() {
        assertEquals("gsk_plainoldkey", KeyVault.decrypt("gsk_plainoldkey"));
        assertEquals("", KeyVault.decrypt(""));
        assertEquals("", KeyVault.decrypt(null));
        assertEquals("", KeyVault.encrypt(""));
    }
}
