package com.juneth.ota_updates_backend.entity;

import com.juneth.ota_updates_backend.enums.PairingStatus;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(name = "pairing_sessions")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PairingSession {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "temp_id", nullable = false, unique = true, length = 16)
    private String tempId;

    @Column(name = "device_name", nullable = false)
    private String deviceName;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "chip_type_id", nullable = false)
    private ChipType chipType;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(
            name = "pairing_session_groups",
            joinColumns = @JoinColumn(name = "pairing_session_id")
    )
    @Column(name = "group_id")
    @Builder.Default
    private Set<UUID> groupIds = new HashSet<>();

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private PairingStatus status = PairingStatus.PENDING;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "device_id")
    private Device device;

    @Column(name = "claimed_mac_address", length = 17)
    private String claimedMacAddress;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "claimed_at")
    private LocalDateTime claimedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
