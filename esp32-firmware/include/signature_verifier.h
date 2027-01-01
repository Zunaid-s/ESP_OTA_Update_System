#pragma once

#include <Arduino.h>
#include <stddef.h>
#include <stdint.h>

class SignatureVerifier {
public:
    // Verifies a Base64-encoded ASN.1 DER ECDSA P-256 signature against a 32-byte SHA-256 digest
    // using the embedded SIGNING_PUBLIC_KEY_PEM. Returns true only on valid cryptographic proof.
    static bool verifySha256Base64(const uint8_t digest[32],
                                   const String& signatureBase64,
                                   String& errorOut);
};
