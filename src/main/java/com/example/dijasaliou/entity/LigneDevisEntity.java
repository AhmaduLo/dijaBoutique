package com.example.dijasaliou.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Ligne d'un devis.
 *  - PRODUIT : article du stock (nomProduit = nom du produit dans les achats)
 *  - LIBRE   : prestation hors stock (livraison, main d'œuvre, installation…)
 */
@Entity
@Table(name = "devis_lignes")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LigneDevisEntity {

    public enum TypeLigne {
        PRODUIT,
        LIBRE
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "devis_id", nullable = false,
            foreignKey = @ForeignKey(name = "fk_ligne_devis_devis"))
    private DevisEntity devis;

    @Enumerated(EnumType.STRING)
    @Column(name = "type_ligne", nullable = false, length = 10)
    @Builder.Default
    private TypeLigne typeLigne = TypeLigne.PRODUIT;

    /** Nom du produit (PRODUIT) ou désignation de la prestation (LIBRE). */
    @Column(name = "designation", nullable = false, length = 200)
    private String designation;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "quantite", nullable = false)
    private Double quantite;

    @Column(name = "unite", length = 20)
    @Builder.Default
    private String unite = "pièce";

    @Column(name = "prix_unitaire", nullable = false, precision = 12, scale = 2)
    private BigDecimal prixUnitaire;

    /** Remise en pourcentage (0 à 100). */
    @Column(name = "remise_pourcent", precision = 5, scale = 2)
    @Builder.Default
    private BigDecimal remisePourcent = BigDecimal.ZERO;

    @Column(name = "ordre", nullable = false)
    @Builder.Default
    private Integer ordre = 0;

    /** Prix unitaire après remise (hors TVA). */
    public BigDecimal getPrixUnitaireNet() {
        BigDecimal remise = remisePourcent != null ? remisePourcent : BigDecimal.ZERO;
        BigDecimal facteur = BigDecimal.ONE.subtract(remise.divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP));
        return prixUnitaire.multiply(facteur).setScale(2, RoundingMode.HALF_UP);
    }

    /** Montant de la ligne après remise (hors TVA). */
    public BigDecimal getMontantNet() {
        BigDecimal remise = remisePourcent != null ? remisePourcent : BigDecimal.ZERO;
        BigDecimal brut = prixUnitaire.multiply(BigDecimal.valueOf(quantite));
        BigDecimal facteur = BigDecimal.ONE.subtract(remise.divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP));
        return brut.multiply(facteur).setScale(2, RoundingMode.HALF_UP);
    }

    /** Montant brut de la ligne (avant remise). */
    public BigDecimal getMontantBrut() {
        return prixUnitaire.multiply(BigDecimal.valueOf(quantite)).setScale(2, RoundingMode.HALF_UP);
    }
}
