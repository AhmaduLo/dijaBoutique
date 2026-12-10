package com.example.dijasaliou.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Devis — proposition commerciale chiffrée remise à un client.
 *
 * - Ne touche PAS au stock : c'est une simple proposition.
 * - Le stock n'est déduit qu'à la conversion en ventes (statut CONVERTI).
 * - Lignes "produit" (issues du stock) ou "libres" (services, livraison, main d'œuvre…).
 * - TVA optionnelle, appliquée sur le total après remises de ligne.
 */
@Entity
@Table(
        name = "devis",
        indexes = {
                @Index(name = "idx_devis_tenant", columnList = "tenant_id"),
                @Index(name = "idx_devis_statut", columnList = "statut"),
                @Index(name = "idx_devis_client", columnList = "client_nom")
        }
)
@org.hibernate.annotations.Filter(
        name = "tenantFilter",
        condition = "tenant_id = (SELECT t.id FROM tenants t WHERE t.tenant_uuid = :tenantId)"
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DevisEntity extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(length = 36)
    private String id;

    public enum Statut {
        BROUILLON,
        ENVOYE,
        ACCEPTE,
        REFUSE,
        EXPIRE,
        CONVERTI
    }

    @Column(name = "numero_devis", nullable = false, unique = true, length = 25)
    private String numeroDevis;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tenant_id", nullable = false,
            foreignKey = @ForeignKey(name = "fk_devis_tenant"))
    private TenantEntity tenant;

    // ─── Client ───────────────────────────────────────────────
    @Column(name = "client_nom", nullable = false, length = 100)
    private String clientNom;

    /** Client enregistré (optionnel) — utile pour convertir en vente à crédit. */
    @Column(name = "client_id", length = 36)
    private String clientId;

    @Column(name = "telephone_client", length = 20)
    private String telephoneClient;

    @Column(name = "email_client", length = 150)
    private String emailClient;

    @Column(name = "adresse_client", length = 255)
    private String adresseClient;

    // ─── Dates ────────────────────────────────────────────────
    @Column(name = "date_devis", nullable = false)
    private LocalDate dateDevis;

    @Column(name = "date_validite", nullable = false)
    private LocalDate dateValidite;

    // ─── Montants ─────────────────────────────────────────────
    @Column(name = "tva_active", nullable = false)
    @Builder.Default
    private Boolean tvaActive = false;

    @Column(name = "taux_tva", precision = 5, scale = 2)
    private BigDecimal tauxTva;

    @Column(name = "devise_code", length = 10, nullable = false)
    @Builder.Default
    private String deviseCode = "XOF";

    /**
     * Taux de la devise du devis au moment de sa création (1 unité = tauxChange XOF).
     * Sert à convertir les prix si la boutique a changé de devise avant la conversion en vente.
     * NULL pour les devis créés avant l'ajout du champ → taux actuel de la devise.
     */
    @Column(name = "taux_change")
    private Double tauxChange;

    // ─── Divers ───────────────────────────────────────────────
    @Column(name = "note", length = 1000)
    private String note;

    @Enumerated(EnumType.STRING)
    @Column(name = "statut", nullable = false, length = 20)
    @Builder.Default
    private Statut statut = Statut.BROUILLON;

    @Column(name = "date_conversion")
    private LocalDateTime dateConversion;

    /** groupeVenteId des ventes créées à la conversion (pour retrouver le panier). */
    @Column(name = "groupe_vente_id", length = 36)
    private String groupeVenteId;

    /** Signature du client « bon pour accord » (voir SignatureEntity). */
    @Column(name = "signature_client_id", length = 36)
    private String signatureClientId;

    /**
     * Renseigné quand les ventes issues de la conversion ont toutes été supprimées :
     * le devis repasse alors en ACCEPTE (reconvertible) et garde cette trace.
     */
    @Column(name = "vente_annulee_le")
    private LocalDateTime venteAnnuleeLe;

    @Column(name = "cree_par", length = 150)
    private String creePar;

    @OneToMany(mappedBy = "devis", cascade = CascadeType.ALL,
               orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("ordre ASC")
    @Builder.Default
    private List<LigneDevisEntity> lignes = new ArrayList<>();
}
