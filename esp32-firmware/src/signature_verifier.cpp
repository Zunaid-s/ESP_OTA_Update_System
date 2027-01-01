#include "signature_verifier.h"

#include <mbedtls/base64.h>
#include <mbedtls/pk.h>
#include <psa/crypto.h>

#if __has_include("signing_public_key.h")
#include "signing_public_key.h"
#else
#error "Missing include/signing_public_key.h. Run 'ota signing keygen' or copy include/signing_public_key.h.example."
#endif

static bool ensurePsaCryptoReady() {
    static bool initialized = false;
    if (initialized) {
        return true;
    }
    if (psa_crypto_init() != PSA_SUCCESS) {
        return false;
    }
    initialized = true;
    return true;
}

bool SignatureVerifier::verifySha256Base64(const uint8_t digest[32],
                                           const String& signatureBase64,
                                           String& errorOut) {
    if (digest == nullptr) {
        errorOut = "Internal error: null SHA-256 digest";
        return false;
    }

    String cleanSig = signatureBase64;
    cleanSig.trim();
    cleanSig.replace("\n", "");
    cleanSig.replace("\r", "");
    cleanSig.replace(" ", "");
    cleanSig.replace("\t", "");
    if (cleanSig.isEmpty()) {
        errorOut = "Empty firmware signature";
        return false;
    }

    const char* pubPem = SIGNING_PUBLIC_KEY_PEM;
    size_t pubPemLen = strlen(pubPem);
    if (pubPemLen == 0) {
        errorOut = "Embedded signing public key is empty";
        return false;
    }

    if (!ensurePsaCryptoReady()) {
        errorOut = "PSA Crypto initialization failed";
        return false;
    }

    // Decode Base64 ASN.1 DER ECDSA P-256 signature (typically 70-72 bytes; allow up to 128 bytes).
    uint8_t sigBytes[128];
    size_t sigLen = 0;
    int b64Ret = mbedtls_base64_decode(
        sigBytes,
        sizeof(sigBytes),
        &sigLen,
        reinterpret_cast<const unsigned char*>(cleanSig.c_str()),
        cleanSig.length()
    );
    if (b64Ret != 0 || sigLen == 0) {
        errorOut = "Invalid Base64 ECDSA signature (err=" + String(b64Ret) + ")";
        return false;
    }

    mbedtls_pk_context pk;
    mbedtls_pk_init(&pk);

    // mbedtls_pk_parse_public_key expects keylen including the trailing NUL byte for PEM.
    int parseRet = mbedtls_pk_parse_public_key(
        &pk,
        reinterpret_cast<const unsigned char*>(pubPem),
        pubPemLen + 1
    );
    if (parseRet != 0) {
        mbedtls_pk_free(&pk);
        errorOut = "Failed to parse embedded ECDSA P-256 public key (err=" + String(parseRet) + ")";
        return false;
    }

    if (!mbedtls_pk_can_do_psa(&pk, PSA_ALG_ECDSA(PSA_ALG_SHA_256), PSA_KEY_USAGE_VERIFY_HASH)
        || mbedtls_pk_get_bitlen(&pk) != 256) {
        mbedtls_pk_free(&pk);
        errorOut = "Embedded signing key must be ECDSA P-256";
        return false;
    }

    int verifyRet = mbedtls_pk_verify(
        &pk,
        MBEDTLS_MD_SHA256,
        digest,
        32,
        sigBytes,
        sigLen
    );
    mbedtls_pk_free(&pk);

    if (verifyRet != 0) {
        errorOut = "ECDSA P-256 signature verification failed (err=" + String(verifyRet) + ")";
        return false;
    }

    return true;
}
