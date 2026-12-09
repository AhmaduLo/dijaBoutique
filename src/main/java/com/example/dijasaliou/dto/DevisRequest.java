package com.example.dijasaliou.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Création / modification d'un devis.
 */
@Data
public class DevisRequest {

    @NotBlank(message = "Le nom du client est obligatoire")
    @Size(max = 100, message = "Le nom du client ne peut dépasser 100 caractères")
    private String clientNom;

    @Size(max = 36)
    private String clientId;

    @Size(max = 20, message = "Le téléphone ne peut dépasser 20 caractères")
    private String telephoneClient;

    @Size(max = 150, message = "L'email ne peut dépasser 150 caractères")
    private String emailClient;

    @Size(max = 255, message = "L'adresse ne peut dépasser 255 caractères")
    private String adresseClient;

    /** Date du devis (défaut : aujourd'hui). */
    private LocalDate dateDevis;

    /** Date de fin de validité (défaut : date du devis + 30 jours). */
    private LocalDate dateValidite;

    private Boolean tvaActive;

    @DecimalMin(value = "0.0", message = "Le taux de TVA ne peut être négatif")
    @DecimalMax(value = "100.0", message = "Le taux de TVA ne peut dépasser 100 %")
    private BigDecimal tauxTva;

    @Size(max = 1000, message = "La note ne peut dépasser 1000 caractères")
    private String note;

    @NotEmpty(message = "Le devis doit contenir au moins une ligne")
    @Valid
    private List<LigneRequest> lignes;

    @Data
    public static class LigneRequest {

        /** PRODUIT (défaut) ou LIBRE. */
        private String typeLigne;

        @NotBlank(message = "La désignation de la ligne est obligatoire")
        @Size(max = 200, message = "La désignation ne peut dépasser 200 caractères")
        private String designation;

        @Size(max = 500, message = "La description ne peut dépasser 500 caractères")
        private String description;

        @NotNull(message = "La quantité est obligatoire")
        @Positive(message = "La quantité doit être positive")
        private Double quantite;

        @Size(max = 20)
        private String unite;

        @NotNull(message = "Le prix unitaire est obligatoire")
        @DecimalMin(value = "0.0", message = "Le prix unitaire ne peut être négatif")
        private BigDecimal prixUnitaire;

        @DecimalMin(value = "0.0", message = "La remise ne peut être négative")
        @DecimalMax(value = "100.0", message = "La remise ne peut dépasser 100 %")
        private BigDecimal remisePourcent;
    }
}
