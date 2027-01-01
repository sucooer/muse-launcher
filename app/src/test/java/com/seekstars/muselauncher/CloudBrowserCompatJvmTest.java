package com.seekstars.muselauncher;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CloudBrowserCompatJvmTest {
    @Test
    public void allowedOriginsCoverApexAndSubdomainsOnly() {
        assertEquals(2, CloudBrowserCompat.ALLOWED_ORIGINS.size());
        assertTrue(CloudBrowserCompat.ALLOWED_ORIGINS.contains("https://muse.ai"));
        assertTrue(CloudBrowserCompat.ALLOWED_ORIGINS.contains("https://*.muse.ai"));
    }

    @Test
    public void scriptUsesEs5IdempotentWrapperAndDoesNotBlockConfigure() {
        String script = CloudBrowserCompat.SCRIPT;
        assertTrue(script.contains("avc[13]"));
        assertTrue(script.contains("__museH264CompatWrapped"));
        assertTrue(script.contains("Object.getOwnPropertyDescriptor"));
        assertFalse("Should not skip iframes via window !== window.top",
                script.contains("window !== window.top"));
        assertFalse("Should not override VideoDecoder.prototype.configure synchronously",
                script.contains("prototype.configure"));
        assertFalse("Should remain ES5-compatible (no const/let/arrow)",
                script.contains("=>") || script.contains("const ") || script.contains("let "));
    }
}
