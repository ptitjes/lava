package io.github.ptitjes.lava.ui.util

/**
 * Whether this platform supports custom CA certificate pinning (PEM / SHA-256 fingerprint / `CaPin`
 * token) on Hub HTTPS/WSS connections.
 */
public expect val supportsCustomCaPinning: Boolean
