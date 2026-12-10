package com.example.dijasaliou.dto;

import com.example.dijasaliou.entity.DevisEntity;
import com.example.dijasaliou.entity.LigneDevisEntity;
import com.example.dijasaliou.entity.TenantEntity;
import com.example.dijasaliou.entity.UserEntity;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DevisDto {

    private String id;
    private String numeroDevis;
    private String statut;
    private LocalDateTime dateCreation;
    private LocalDate dateDevis;
    private LocalDate dateValidite;
    private LocalDateTime dateConversion;
    private String groupeVenteId;
    private LocalDateTime venteAnnuleeLe;
    private String creePar;
    /** Le client a signé le devis (bon pour accord). L'image se lit via GET /devis/{id}/signature. */
    private Boolean signe;

    // Client
    private String clientNom;
    private String clientId;
    private String telephoneClient;
    private String emailClient;
    private String adresseClient;

    private String note;
    private String deviseCode;
    /** Taux de la devise du devis (1 unité = tauxChange XOF). */
    private Double tauxChange;

    /**
     * Devise dans laquelle le devis a été établi, si elle diffère de la devise actuelle
     * de la boutique (les montants ci-dessous sont alors convertis). null sinon.
     */
    private String deviseOrigine;
    /** Total TTC dans la devise d'origine (renseigné seulement si deviseOrigine != null). */
    private BigDecimal totalTTCOrigine;

    // Montants
    private Boolean tvaActive;
    private BigDecimal tauxTva;
    /** Somme des montants bruts (avant remise). */
    private BigDecimal totalBrut;
    /** Total des remises de ligne. */
    private BigDecimal totalRemise;
    /** Total après remises, hors TVA. */
    private BigDecimal totalHT;
    private BigDecimal montantTva;
    /** Total à payer (TTC si TVA active, sinon = totalHT). */
    private BigDecimal totalTTC;

    private List<LigneDto> lignes;

    // Infos entreprise (impression)
    private String nomEntreprise;
    private String adresseTenant;
    private String villeTenant;
    private String paysTenant;
    private String nineaSiretTenant;
    private String telephoneTenant;
    private String emailTenant;
    private String proprietaireTenant;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LigneDto {
        private String id;
        private String typeLigne;
        private String designation;
        private String description;
        private Double quantite;
        private String unite;
        private BigDecimal prixUnitaire;
        private BigDecimal remisePourcent;
        private BigDecimal montantNet;
    }

    public static DevisDto fromEntity(DevisEntity d, UserEntity admin) {
        List<LigneDevisEntity> lignes = d.getLignes() == null ? List.of() : d.getLignes();

        BigDecimal totalBrut = lignes.stream().map(LigneDevisEntity::getMontantBrut)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalHT = lignes.stream().map(LigneDevisEntity::getMontantNet)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean tva = Boolean.TRUE.equals(d.getTvaActive());
        BigDecimal taux = d.getTauxTva() != null ? d.getTauxTva() : BigDecimal.ZERO;
        BigDecimal montantTva = tva
                ? totalHT.multiply(taux).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        TenantEntity t = d.getTenant();
        DevisDto dto = DevisDto.builder()
                .id(d.getId())
                .numeroDevis(d.getNumeroDevis())
                .statut(d.getStatut() != null ? d.getStatut().name() : null)
                .dateCreation(d.getCreatedDate())
                .dateDevis(d.getDateDevis())
                .dateValidite(d.getDateValidite())
                .dateConversion(d.getDateConversion())
                .groupeVenteId(d.getGroupeVenteId())
                .venteAnnuleeLe(d.getVenteAnnuleeLe())
                .creePar(d.getCreePar())
                .signe(d.getSignatureClientId() != null)
                .clientNom(d.getClientNom())
                .clientId(d.getClientId())
                .telephoneClient(d.getTelephoneClient())
                .emailClient(d.getEmailClient())
                .adresseClient(d.getAdresseClient())
                .note(d.getNote())
                .deviseCode(d.getDeviseCode())
                .tauxChange(d.getTauxChange())
                .tvaActive(tva)
                .tauxTva(d.getTauxTva())
                .totalBrut(totalBrut)
                .totalRemise(totalBrut.subtract(totalHT))
                .totalHT(totalHT)
                .montantTva(montantTva)
                .totalTTC(totalHT.add(montantTva))
                .lignes(lignes.stream().map(DevisDto::ligneToDto).toList())
                .nomEntreprise(t != null ? t.getNomEntreprise() : null)
                .adresseTenant(t != null ? t.getAdresse() : null)
                .villeTenant(t != null ? t.getVille() : null)
                .paysTenant(t != null ? t.getPays() : null)
                .nineaSiretTenant(t != null ? t.getNineaSiret() : null)
                .build();

        if (admin != null) {
            dto.setTelephoneTenant(admin.getNumeroTelephone());
            dto.setEmailTenant(admin.getEmail());
            dto.setProprietaireTenant(admin.getPrenom() + " " + admin.getNom());
        }
        return dto;
    }

    /**
     * Convertit tous les montants pour l'affichage dans la devise actuelle de la boutique
     * (même logique que les ventes : la boutique voit tout dans sa devise du moment).
     */
    public DevisDto convertirPourAffichage(BigDecimal facteur, String deviseAffichage, Double tauxAffichage) {
        if (facteur == null || deviseAffichage == null || deviseAffichage.equals(deviseCode)) return this;
        this.deviseOrigine = this.deviseCode;
        this.totalTTCOrigine = this.totalTTC;
        this.deviseCode = deviseAffichage;
        this.tauxChange = tauxAffichage;
        this.totalBrut = conv(totalBrut, facteur);
        this.totalHT = conv(totalHT, facteur);
        this.montantTva = conv(montantTva, facteur);
        this.totalTTC = this.totalHT.add(this.montantTva);
        this.totalRemise = this.totalBrut.subtract(this.totalHT);
        if (lignes != null) {
            for (LigneDto l : lignes) {
                l.setPrixUnitaire(conv(l.getPrixUnitaire(), facteur));
                l.setMontantNet(conv(l.getMontantNet(), facteur));
            }
        }
        return this;
    }

    private static BigDecimal conv(BigDecimal v, BigDecimal f) {
        return v == null ? null : v.multiply(f).setScale(2, RoundingMode.HALF_UP);
    }

    private static LigneDto ligneToDto(LigneDevisEntity l) {
        return LigneDto.builder()
                .id(l.getId())
                .typeLigne(l.getTypeLigne() != null ? l.getTypeLigne().name() : null)
                .designation(l.getDesignation())
                .description(l.getDescription())
                .quantite(l.getQuantite())
                .unite(l.getUnite())
                .prixUnitaire(l.getPrixUnitaire())
                .remisePourcent(l.getRemisePourcent())
                .montantNet(l.getMontantNet())
                .build();
    }
}
