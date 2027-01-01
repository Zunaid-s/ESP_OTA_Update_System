package com.juneth.ota_updates_backend.service;

import com.juneth.ota_updates_backend.exception.InvalidOperationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FirmwareSignatureServiceTest {

    private static KeyPair generateP256KeyPair() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        return kpg.generateKeyPair();
    }

    private static String toPublicPem(KeyPair kp) {
        String b64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8))
                .encodeToString(kp.getPublic().getEncoded());
        return "-----BEGIN PUBLIC KEY-----\n" + b64 + "\n-----END PUBLIC KEY-----\n";
    }

    private static String signBase64(byte[] data, KeyPair kp) throws Exception {
        Signature sig = Signature.getInstance("SHA256withECDSA");
        sig.initSign(kp.getPrivate());
        sig.update(data);
        return Base64.getEncoder().encodeToString(sig.sign());
    }

    private static MockMultipartFile firmwareFile(byte[] content) {
        return new MockMultipartFile("file", "app.bin", "application/octet-stream", content);
    }

    @Test
    @DisplayName("Valid ECDSA P-256 signature verifies with inline PEM and file PEM")
    void shouldVerifyValidSignature() throws Exception {
        KeyPair kp = generateP256KeyPair();
        byte[] fw = "esp32-firmware-payload-v1.0.0".getBytes(StandardCharsets.UTF_8);
        String signature = signBase64(fw, kp);
        String pem = toPublicPem(kp);

        FirmwareSignatureService inlineSvc = new FirmwareSignatureService(true, "", pem);
        assertThatCode(() -> inlineSvc.verifySignature(firmwareFile(fw), signature))
                .doesNotThrowAnyException();

        Path tempKey = Files.createTempFile("ota-pub-", ".pem");
        try {
            Files.writeString(tempKey, pem, StandardCharsets.UTF_8);
            FirmwareSignatureService fileSvc = new FirmwareSignatureService(true, tempKey.toString(), "");
            assertThatCode(() -> fileSvc.verifySignature(firmwareFile(fw), signature))
                    .doesNotThrowAnyException();
        } finally {
            Files.deleteIfExists(tempKey);
        }
    }

    @Test
    @DisplayName("Rejects tampered binary, wrong signing key, malformed Base64, and blank signature")
    void shouldRejectInvalidSignatures() throws Exception {
        KeyPair kp = generateP256KeyPair();
        KeyPair otherKp = generateP256KeyPair();
        byte[] fw = "original-firmware".getBytes(StandardCharsets.UTF_8);
        byte[] tampered = "tampered-firmware".getBytes(StandardCharsets.UTF_8);
        String validSig = signBase64(fw, kp);
        String wrongKeySig = signBase64(fw, otherKp);

        FirmwareSignatureService svc = new FirmwareSignatureService(true, "", toPublicPem(kp));

        assertThatThrownBy(() -> svc.verifySignature(firmwareFile(tampered), validSig))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("Invalid ECDSA P-256 firmware signature");

        assertThatThrownBy(() -> svc.verifySignature(firmwareFile(fw), wrongKeySig))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("Invalid ECDSA P-256 firmware signature");

        assertThatThrownBy(() -> svc.verifySignature(firmwareFile(fw), "not!valid!base64"))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("valid Base64");

        assertThatThrownBy(() -> svc.verifySignature(firmwareFile(fw), "   "))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("mandatory");
    }

    @Test
    @DisplayName("Rejects RSA public key and missing key configuration when enabled")
    void shouldRejectNonP256KeyAndMissingKey() throws Exception {
        byte[] fw = "firmware".getBytes(StandardCharsets.UTF_8);
        String dummySig = Base64.getEncoder().encodeToString(new byte[]{0x30, 0x06, 0x02, 0x01, 0x01, 0x02, 0x01, 0x01});

        FirmwareSignatureService missingKeySvc = new FirmwareSignatureService(true, "", "");
        assertThatThrownBy(() -> missingKeySvc.verifySignature(firmwareFile(fw), dummySig))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("no ECDSA P-256 public key is configured");

        KeyPairGenerator rsaKpg = KeyPairGenerator.getInstance("RSA");
        rsaKpg.initialize(2048);
        KeyPair rsaKp = rsaKpg.generateKeyPair();
        String rsaPem = toPublicPem(rsaKp);

        FirmwareSignatureService rsaSvc = new FirmwareSignatureService(true, "", rsaPem);
        assertThatThrownBy(() -> rsaSvc.verifySignature(firmwareFile(fw), dummySig))
                .isInstanceOf(InvalidOperationException.class)
                .hasMessageContaining("Failed to parse ECDSA P-256 public key");
    }

    @Test
    @DisplayName("Skips cryptographic verification when explicitly disabled")
    void shouldSkipWhenDisabled() {
        FirmwareSignatureService svc = new FirmwareSignatureService(false, "", "");
        assertThatCode(() -> svc.verifySignature(firmwareFile("fw".getBytes(StandardCharsets.UTF_8)), "dev-placeholder"))
                .doesNotThrowAnyException();
    }
}
