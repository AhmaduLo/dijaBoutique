package com.example.dijasaliou.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * Signature dessinée (image PNG en data URL) : celle de la boutique, imprimée sur
 * toutes ses factures et devis, ou celle d'un client sur une vente ou un devis.
 *
 * Stockée à part pour ne pas alourdir le chargement des ventes, devis et boutiques :
 * ceux-ci ne gardent que l'identifiant de la signature.
 */
@Entity
@Table(name = "signatures", indexes = @Index(name = "idx_signature_tenant", columnList = "tenant_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SignatureEntity {

    public enum Type { BOUTIQUE, CLIENT }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tenant_id", nullable = false, foreignKey = @ForeignKey(name = "fk_signature_tenant"))
    private TenantEntity tenant;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Type type;

    /** Image PNG en data URL (data:image/png;base64,...). */
    @Lob
    @Column(nullable = false, length = 1_000_000) // MEDIUMTEXT sous MySQL (TINYTEXT sans longueur)
    private String image;

    @Column(name = "date_signature", nullable = false)
    private LocalDateTime dateSignature;
}
