package com.juneth.ota_updates_backend.service;

import com.juneth.ota_updates_backend.exception.InvalidOperationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.security.interfaces.ECPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * Verifies offline-generated ECDSA P-256 (secp256r1) + SHA-256 firmware signatures.
 *
 * <p>Only the public key is ever configured on the backend; signing happens strictly
 * client-side/offline using the corresponding private key. Expected signature format is
 * standard ASN.1 DER bytes encoded as Base64 (matching OpenSSL {@code dgst -sha256 -sign},
 * Python {@code cryptography}, Java {@code SHA256withECDSA}, and ESP32 mbedTLS/PSA).</p>
 */
@Service
@Slf4j
public class FirmwareSignatureService {

    private static final String SIGNATURE_ALGORITHM = "SHA256withECDSA";
    private static final String PEM_HEADER = "-----BEGIN PUBLIC KEY-----";
    private static final String PEM_FOOTER = "-----END PUBLIC KEY-----";

    private final boolean verificationEnabled;
    private final String publicKeyPath;
    private final String inlinePublicKeyPem;

    private volatile PublicKey cachedPublicKey;

    public FirmwareSignatureService(
            @Value("${app.signing.verification-enabled:true}") boolean verificationEnabled,
            @Value("${app.signing.public-key-path:}") String publicKeyPath,
            @Value("${app.signing.public-key:}") String inlinePublicKeyPem) {
        this.verificationEnabled = verificationEnabled;
        this.publicKeyPath = publicKeyPath != null ? publicKeyPath.trim() : "";
        this.inlinePublicKeyPem = inlinePublicKeyPem != null ? inlinePublicKeyPem.trim() : "";
    }

    public boolean isVerificationEnabled() {
        return verificationEnabled;
    }

    /**
     * Verifies the Base64-encoded ASN.1 DER ECDSA P-256 signature over the raw firmware stream.
     *
     * @throws InvalidOperationException when verification is enabled and the key, encoding,
     *                                   or cryptographic signature is missing or invalid
     */
    public void verifySignature(MultipartFile file, String signatureBase64) {
        if (!verificationEnabled) {
            log.debug("Firmware signature verification is disabled via app.signing.verification-enabled=false");
            return;
        }

        if (signatureBase64 == null || signatureBase64.isBlank()) {
            throw new InvalidOperationException("Firmware signature is mandatory. Unsigned firmware is rejected by nodes.");
        }

        byte[] signatureBytes;
        try {
            String normalized = signatureBase64.replaceAll("\\s+", "");
            signatureBytes = Base64.getDecoder().decode(normalized);
        } catch (IllegalArgumentException ex) {
            throw new InvalidOperationException("Firmware signature must be valid Base64-encoded ECDSA P-256 DER bytes.");
        }

        if (signatureBytes.length == 0) {
            throw new InvalidOperationException("Decoded firmware signature is empty.");
        }

        PublicKey publicKey = resolvePublicKey();

        try (InputStream in = file.getInputStream()) {
            Signature verifier = Signature.getInstance(SIGNATURE_ALGORITHM);
            verifier.initVerify(publicKey);

            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = in.read(buffer)) != -1) {
                verifier.update(buffer, 0, bytesRead);
            }

            if (!verifier.verify(signatureBytes)) {
                throw new InvalidOperationException(
                        "Invalid ECDSA P-256 firmware signature. Binary may be tampered or signed with the wrong key.");
            }
        } catch (SignatureException ex) {
            throw new InvalidOperationException(
                    "Invalid ECDSA P-256 firmware signature format or verification error: " + ex.getMessage());
        } catch (IOException ex) {
            throw new InvalidOperationException("Failed to read firmware binary for signature verification: " + ex.getMessage());
        } catch (GeneralSecurityException ex) {
            throw new InvalidOperationException("Cryptographic signature verification failed: " + ex.getMessage());
        }
    }

    /**
     * Parses a SubjectPublicKeyInfo PEM string and enforces that it is an EC P-256 public key.
     */
    static PublicKey parseEcP256PublicKeyPem(String pem) {
        if (pem == null || !pem.contains(PEM_HEADER) || !pem.contains(PEM_FOOTER)) {
            throw new InvalidOperationException(
                    "Invalid ECDSA public key format. Expected PEM SubjectPublicKeyInfo ('BEGIN PUBLIC KEY').");
        }

        String stripped = pem
                .replace(PEM_HEADER, "")
                .replace(PEM_FOOTER, "")
                .replaceAll("\\s+", "");

        byte[] derBytes;
        try {
            derBytes = Base64.getDecoder().decode(stripped);
        } catch (IllegalArgumentException ex) {
            throw new InvalidOperationException("Public key PEM contains invalid Base64 data.");
        }

        try {
            KeyFactory keyFactory = KeyFactory.getInstance("EC");
            PublicKey key = keyFactory.generatePublic(new X509EncodedKeySpec(derBytes));
            if (!(key instanceof ECPublicKey ecKey)
                    || ecKey.getParams().getCurve().getField().getFieldSize() != 256) {
                throw new InvalidOperationException("Signing public key must use the ECDSA P-256 (secp256r1) curve.");
            }
            return key;
        } catch (GeneralSecurityException ex) {
            throw new InvalidOperationException("Failed to parse ECDSA P-256 public key: " + ex.getMessage());
        }
    }

    private PublicKey resolvePublicKey() {
        PublicKey key = cachedPublicKey;
        if (key != null) {
            return key;
        }
        synchronized (this) {
            if (cachedPublicKey != null) {
                return cachedPublicKey;
            }
            String pem = loadConfiguredPem();
            cachedPublicKey = parseEcP256PublicKeyPem(pem);
            log.info("Loaded ECDSA P-256 firmware signing public key for upload verification");
            return cachedPublicKey;
        }
    }

    private String loadConfiguredPem() {
        if (!inlinePublicKeyPem.isEmpty()) {
            return inlinePublicKeyPem.replace("\\n", "\n");
        }
        if (!publicKeyPath.isEmpty()) {
            Path path = Path.of(publicKeyPath);
            if (!Files.isRegularFile(path)) {
                throw new InvalidOperationException(
                        "Configured signing public key file does not exist: " + path.toAbsolutePath());
            }
            try {
                return Files.readString(path, StandardCharsets.UTF_8);
            } catch (IOException ex) {
                throw new InvalidOperationException(
                        "Failed to read signing public key file '" + path.toAbsolutePath() + "': " + ex.getMessage());
            }
        }
        throw new InvalidOperationException(
                "Firmware signature verification is enabled, but no ECDSA P-256 public key is configured. "
                        + "Generate a keypair with 'ota signing keygen' and set OTA_SIGNING_PUBLIC_KEY_PATH "
                        + "(or app.signing.public-key-path).");
    }
}
