package com.juneth.ota_updates_backend.service;

import com.juneth.ota_updates_backend.exception.InvalidOperationException;
import com.juneth.ota_updates_backend.exception.ResourceNotFoundException;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

@Service
@Slf4j
public class FirmwareStorageService {

    private final Path storageLocation;

    public FirmwareStorageService(@Value("${app.firmware.storage-path:./firmware-storage}") String storagePath) {
        this.storageLocation = Paths.get(storagePath).toAbsolutePath().normalize();
    }

    @PostConstruct
    public void init() {
        try {
            Files.createDirectories(storageLocation);
            log.info("Firmware storage directory initialized at: {}", storageLocation);
        } catch (IOException e) {
            log.error("Could not initialize firmware storage directory: {}", storageLocation, e);
            throw new InvalidOperationException("Could not initialize storage directory: " + e.getMessage());
        }
    }

    public String store(MultipartFile file, String storedFileName) {
        if (file == null || file.isEmpty()) {
            throw new InvalidOperationException("Cannot store an empty file");
        }

        try {
            Path destinationFile = this.storageLocation.resolve(Paths.get(storedFileName)).normalize().toAbsolutePath();

            if (!destinationFile.getParent().equals(this.storageLocation.toAbsolutePath())) {
                throw new InvalidOperationException("Cannot store file outside current storage directory");
            }

            try (InputStream inputStream = file.getInputStream()) {
                Files.copy(inputStream, destinationFile, StandardCopyOption.REPLACE_EXISTING);
            }

            log.info("Stored firmware binary at: {}", destinationFile);
            return destinationFile.toString();
        } catch (IOException e) {
            log.error("Failed to store file: {}", storedFileName, e);
            throw new InvalidOperationException("Failed to store file: " + e.getMessage());
        }
    }

    public String calculateSha256(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new InvalidOperationException("Cannot calculate checksum for an empty file");
        }

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream is = file.getInputStream();
                 DigestInputStream dis = new DigestInputStream(is, digest)) {
                byte[] buffer = new byte[8192];
                while (dis.read(buffer) != -1) {
                    // reading updates the digest
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException | IOException e) {
            log.error("Failed to calculate SHA-256 checksum", e);
            throw new InvalidOperationException("Failed to calculate checksum: " + e.getMessage());
        }
    }

    public Path load(String fileName) {
        Path resolved = storageLocation.resolve(fileName).normalize().toAbsolutePath();
        if (!resolved.startsWith(storageLocation)) {
            throw new InvalidOperationException("Cannot read file outside storage directory");
        }
        return resolved;
    }

    public Resource loadAsResource(String fileName) {
        try {
            Path file = load(fileName);
            Resource resource = new UrlResource(file.toUri());
            if (resource.exists() && resource.isReadable()) {
                return resource;
            }
            throw new ResourceNotFoundException("Firmware binary file not found on storage: " + file.getFileName());
        } catch (MalformedURLException e) {
            throw new InvalidOperationException("Could not read file: " + fileName);
        }
    }

    public void delete(String fileName) {
        try {
            Path file = load(fileName);
            Files.deleteIfExists(file);
            log.info("Deleted firmware file: {}", file);
        } catch (IOException e) {
            log.warn("Could not delete firmware file: {}", fileName, e);
        }
    }

    public Path getStorageLocation() {
        return storageLocation;
    }
}
