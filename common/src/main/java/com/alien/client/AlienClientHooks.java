package com.alien.client;

/**
 * Common-side bridge to client-only behaviour. Common code must not import a screen directly, or a dedicated server
 * would load client rendering classes. Each loader registers the real opener during client setup; the server keeps the
 * no-op.
 */
public final class AlienClientHooks {

    private static Runnable fieldManualScreenOpener = () -> {};

    private AlienClientHooks() {
        throw new UnsupportedOperationException();
    }

    public static void registerFieldManualScreenOpener(Runnable opener) {
        fieldManualScreenOpener = opener == null ? () -> {} : opener;
    }

    public static void openFieldManualScreen() {
        fieldManualScreenOpener.run();
    }
}
