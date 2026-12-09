package com.example.dijasaliou.service;

import com.example.dijasaliou.dto.ConvertirDevisRequest;
import com.example.dijasaliou.dto.DevisDto;
import com.example.dijasaliou.dto.DevisRequest;
import com.example.dijasaliou.dto.PagedResponse;
import com.example.dijasaliou.entity.*;
import com.example.dijasaliou.repository.DevisRepository;
import com.example.dijasaliou.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Gestion des devis.
 *
 * Cycle de vie : BROUILLON → ENVOYE → ACCEPTE → CONVERTI
 *                                   ↘ REFUSE
 *                                   ↘ EXPIRE (date de validité dépassée)
 *
 * Un devis ne touche jamais au stock. Seule la conversion crée des ventes
 * (lignes PRODUIT uniquement) via VenteService, qui vérifie et déduit le stock.
 */
@Service
@Slf4j
public class DevisService {

    /** Taux de TVA proposé par défaut (Sénégal : 18 %). */
    public static final BigDecimal TAUX_TVA_DEFAUT = BigDecimal.valueOf(18);
    private static final int VALIDITE_DEFAUT_JOURS = 30;

    /** Statuts dans lesquels le devis est encore modifiable. */
    private static final Set<DevisEntity.Statut> MODIFIABLES =
            EnumSet.of(DevisEntity.Statut.BROUILLON, DevisEntity.Statut.ENVOYE);

    /** Statuts depuis lesquels on peut convertir en ventes. */
    private static final Set<DevisEntity.Statut> CONVERTIBLES =
            EnumSet.of(DevisEntity.Statut.BROUILLON, DevisEntity.Statut.ENVOYE, DevisEntity.Statut.ACCEPTE);

    private final DevisRepository devisRepository;
    private final TenantService tenantService;
    private final UserRepository userRepository;
    private final VenteService venteService;
    private final DeviseService deviseService;

    public DevisService(DevisRepository devisRepository,
                        TenantService tenantService,
                        UserRepository userRepository,
                        VenteService venteService,
                        DeviseService deviseService) {
        this.devisRepository = devisRepository;
        this.tenantService = tenantService;
        this.userRepository = userRepository;
        this.venteService = venteService;
        this.deviseService = deviseService;
    }

    // ==================== LECTURE ====================

    @Transactional(readOnly = true)
    public PagedResponse<DevisDto> getTousPagines(int page, int size, String search, String statut,
                                                  LocalDate dateDebut, LocalDate dateFin) {
        TenantEntity tenant = tenantService.getCurrentTenant();
        PageRequest pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdDate"));
        String searchParam = (search != null && !search.isBlank()) ? search.trim() : null;
        DevisEntity.Statut statutParam = null;
        if (statut != null && !statut.isBlank() && !statut.equals("TOUS")) {
            try { statutParam = DevisEntity.Statut.valueOf(statut); } catch (IllegalArgumentException ignored) { /* pas de filtre */ }
        }
        Page<DevisEntity> devisPage = devisRepository.findAllWithSearch(
                tenant.getId(), statutParam, searchParam, dateDebut, dateFin, pageable);
        UserEntity admin = adminDe(tenant);
        DeviseCourante courante = deviseCourante(tenant);
        return PagedResponse.from(devisPage.map(d -> enDeviseCourante(DevisDto.fromEntity(d, admin), d, courante)));
    }

    @Transactional(readOnly = true)
    public DevisDto getParId(String id) {
        return toDto(trouver(id));
    }

    // ==================== ÉCRITURE ====================

    @Transactional
    public DevisDto creer(DevisRequest request, UserEntity auteur) {
        TenantEntity tenant = tenantService.getCurrentTenant();

        DevisEntity devis = DevisEntity.builder()
                .numeroDevis(genererNumero())
                .tenant(tenant)
                .statut(DevisEntity.Statut.BROUILLON)
                .creePar(auteur != null ? (auteur.getPrenom() + " " + auteur.getNom()).trim() : null)
                .build();
        DeviseCourante courante = deviseCourante(tenant);
        devis.setDeviseCode(courante.code());
        devis.setTauxChange(courante.taux());
        appliquer(devis, request);

        DevisEntity saved = devisRepository.save(devis);
        log.info("[DEVIS] Créé : {} — client '{}' — {} ligne(s)",
                saved.getNumeroDevis(), saved.getClientNom(), saved.getLignes().size());
        return toDto(saved);
    }

    @Transactional
    public DevisDto modifier(String id, DevisRequest request) {
        DevisEntity devis = trouver(id);
        if (!MODIFIABLES.contains(devis.getStatut())) {
            throw new IllegalStateException("Un devis " + libelle(devis.getStatut())
                    + " ne peut plus être modifié. Dupliquez-le pour en faire un nouveau.");
        }
        appliquer(devis, request);
        // Le formulaire affiche (et renvoie) les prix dans la devise actuelle de la boutique.
        DeviseCourante courante = deviseCourante(devis.getTenant());
        devis.setDeviseCode(courante.code());
        devis.setTauxChange(courante.taux());
        DevisEntity saved = devisRepository.save(devis);
        log.info("[DEVIS] Modifié : {}", saved.getNumeroDevis());
        return toDto(saved);
    }

    @Transactional
    public DevisDto changerStatut(String id, DevisEntity.Statut nouveau) {
        DevisEntity devis = trouver(id);
        DevisEntity.Statut actuel = devis.getStatut();

        boolean autorise = switch (nouveau) {
            case ENVOYE -> actuel == DevisEntity.Statut.BROUILLON || actuel == DevisEntity.Statut.ENVOYE;
            case ACCEPTE, REFUSE -> actuel == DevisEntity.Statut.BROUILLON
                    || actuel == DevisEntity.Statut.ENVOYE
                    || actuel == DevisEntity.Statut.EXPIRE;
            default -> false;
        };
        if (!autorise) {
            throw new IllegalStateException("Impossible de passer un devis " + libelle(actuel)
                    + " au statut " + libelle(nouveau) + ".");
        }
        devis.setStatut(nouveau);
        log.info("[DEVIS] {} : {} → {}", devis.getNumeroDevis(), actuel, nouveau);
        return toDto(devisRepository.save(devis));
    }

    /**
     * Convertit le devis en ventes (un seul panier, même groupeVenteId).
     * Seules les lignes PRODUIT deviennent des ventes ; les lignes LIBRES restent sur le devis.
     * Tout ou rien : si le stock d'un article est insuffisant, aucune vente n'est créée.
     */
    @Transactional
    public DevisDto convertirEnVentes(String id, ConvertirDevisRequest request, UserEntity auteur) {
        DevisEntity devis = trouver(id);
        if (!CONVERTIBLES.contains(devis.getStatut())) {
            throw new IllegalStateException("Un devis " + libelle(devis.getStatut()) + " ne peut pas être converti en vente.");
        }

        List<LigneDevisEntity> lignesProduits = devis.getLignes().stream()
                .filter(l -> l.getTypeLigne() == LigneDevisEntity.TypeLigne.PRODUIT)
                .toList();
        if (lignesProduits.isEmpty()) {
            throw new IllegalStateException("Ce devis ne contient aucun article du stock à convertir en vente.");
        }

        VenteEntity.ModePaiementVente mode = VenteEntity.ModePaiementVente.ESPECES;
        if (request != null && request.getModePaiement() != null && !request.getModePaiement().isBlank()) {
            try {
                mode = VenteEntity.ModePaiementVente.valueOf(request.getModePaiement());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Mode de paiement inconnu : " + request.getModePaiement());
            }
        }
        String clientId = (request != null && request.getClientId() != null && !request.getClientId().isBlank())
                ? request.getClientId() : devis.getClientId();
        if (mode == VenteEntity.ModePaiementVente.CREDIT && clientId == null) {
            throw new IllegalArgumentException("Choisissez un client enregistré pour une vente à crédit.");
        }

        BigDecimal facteurTva = BigDecimal.ONE;
        if (Boolean.TRUE.equals(devis.getTvaActive()) && devis.getTauxTva() != null) {
            facteurTva = BigDecimal.ONE.add(devis.getTauxTva().divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP));
        }

        // Change : les prix du devis sont dans SA devise ; la vente est enregistrée dans la devise
        // ACTUELLE de la boutique (VenteService applique la devise courante). On convertit donc
        // via le XOF : prixCourant = prixDevis × tauxDevis / tauxCourant.
        DeviseCourante courante = deviseCourante(devis.getTenant());
        BigDecimal facteurChange = facteurChange(tauxDe(devis), courante.taux());

        String groupeId = UUID.randomUUID().toString();
        for (LigneDevisEntity ligne : lignesProduits) {
            VenteEntity vente = VenteEntity.builder()
                    .nomProduit(ligne.getDesignation())
                    .quantite(ligne.getQuantite())
                    .unite(ligne.getUnite() != null ? ligne.getUnite() : "pièce")
                    .prixUnitaire(ligne.getPrixUnitaireNet().multiply(facteurTva).multiply(facteurChange).setScale(2, RoundingMode.HALF_UP))
                    .client(devis.getClientNom())
                    .telephoneClient(devis.getTelephoneClient())
                    .adresseClient(devis.getAdresseClient())
                    .modePaiement(mode)
                    .clientId(clientId)
                    .dateEcheance(request != null ? request.getDateEcheance() : null)
                    .groupeVenteId(groupeId)
                    .build();
            venteService.creerVente(vente, auteur);
        }

        devis.setStatut(DevisEntity.Statut.CONVERTI);
        devis.setDateConversion(LocalDateTime.now());
        devis.setGroupeVenteId(groupeId);
        if (clientId != null) devis.setClientId(clientId);
        DevisEntity saved = devisRepository.save(devis);

        log.info("[DEVIS] {} converti en {} vente(s) — groupe {} — {} → {} (×{})", devis.getNumeroDevis(),
                lignesProduits.size(), groupeId, devis.getDeviseCode(), courante.code(), facteurChange);
        return toDto(saved);
    }

    /** Crée un nouveau devis BROUILLON identique (nouvelles dates, nouveau numéro). */
    @Transactional
    public DevisDto dupliquer(String id, UserEntity auteur) {
        DevisEntity source = trouver(id);
        TenantEntity tenant = source.getTenant();
        LocalDate aujourdhui = LocalDate.now();
        DeviseCourante courante = deviseCourante(tenant);
        BigDecimal facteurChange = facteurChange(tauxDe(source), courante.taux());

        DevisEntity copie = DevisEntity.builder()
                .numeroDevis(genererNumero())
                .tenant(tenant)
                .statut(DevisEntity.Statut.BROUILLON)
                .clientNom(source.getClientNom())
                .clientId(source.getClientId())
                .telephoneClient(source.getTelephoneClient())
                .emailClient(source.getEmailClient())
                .adresseClient(source.getAdresseClient())
                .dateDevis(aujourdhui)
                .dateValidite(aujourdhui.plusDays(VALIDITE_DEFAUT_JOURS))
                .tvaActive(source.getTvaActive())
                .tauxTva(source.getTauxTva())
                .deviseCode(courante.code())
                .tauxChange(courante.taux())
                .note(source.getNote())
                .creePar(auteur != null ? (auteur.getPrenom() + " " + auteur.getNom()).trim() : null)
                .build();

        List<LigneDevisEntity> lignes = new ArrayList<>();
        for (LigneDevisEntity l : source.getLignes()) {
            lignes.add(LigneDevisEntity.builder()
                    .devis(copie)
                    .typeLigne(l.getTypeLigne())
                    .designation(l.getDesignation())
                    .description(l.getDescription())
                    .quantite(l.getQuantite())
                    .unite(l.getUnite())
                    .prixUnitaire(l.getPrixUnitaire().multiply(facteurChange).setScale(2, RoundingMode.HALF_UP))
                    .remisePourcent(l.getRemisePourcent())
                    .ordre(l.getOrdre())
                    .build());
        }
        copie.setLignes(lignes);

        DevisEntity saved = devisRepository.save(copie);
        log.info("[DEVIS] {} dupliqué en {}", source.getNumeroDevis(), saved.getNumeroDevis());
        return toDto(saved);
    }

    @Transactional
    public void supprimer(String id) {
        DevisEntity devis = trouver(id);
        if (devis.getStatut() == DevisEntity.Statut.CONVERTI) {
            throw new IllegalStateException("Un devis converti en vente ne peut pas être supprimé.");
        }
        devisRepository.delete(devis);
        log.info("[DEVIS] Supprimé : {}", devis.getNumeroDevis());
    }

    /** Tous les jours à 1h : les devis non conclus dont la validité est dépassée passent en EXPIRE. */
    @Scheduled(cron = "0 0 1 * * *")
    @Transactional
    public void expirerDevisPerimes() {
        int n = devisRepository.expirerDevisPerimes(
                EnumSet.of(DevisEntity.Statut.BROUILLON, DevisEntity.Statut.ENVOYE),
                LocalDate.now(), LocalDateTime.now());
        if (n > 0) log.info("[DEVIS] {} devis passé(s) en EXPIRE", n);
    }

    // ==================== PRIVÉ ====================

    /** Charge un devis du tenant courant (404 métier si absent ou d'un autre tenant). */
    private DevisEntity trouver(String id) {
        TenantEntity tenant = tenantService.getCurrentTenant();
        return devisRepository.findByIdAndTenant_Id(id, tenant.getId())
                .orElseThrow(() -> new IllegalArgumentException("Devis introuvable."));
    }

    /** Copie les champs de la requête dans l'entité (création et modification). */
    private void appliquer(DevisEntity devis, DevisRequest r) {
        LocalDate dateDevis = r.getDateDevis() != null ? r.getDateDevis() : LocalDate.now();
        LocalDate dateValidite = r.getDateValidite() != null ? r.getDateValidite() : dateDevis.plusDays(VALIDITE_DEFAUT_JOURS);
        if (dateValidite.isBefore(dateDevis)) {
            throw new IllegalArgumentException("La date de validité doit être postérieure à la date du devis.");
        }

        devis.setClientNom(r.getClientNom().trim());
        devis.setClientId(vide(r.getClientId()));
        devis.setTelephoneClient(vide(r.getTelephoneClient()));
        devis.setEmailClient(vide(r.getEmailClient()));
        devis.setAdresseClient(vide(r.getAdresseClient()));
        devis.setDateDevis(dateDevis);
        devis.setDateValidite(dateValidite);
        boolean tva = Boolean.TRUE.equals(r.getTvaActive());
        devis.setTvaActive(tva);
        devis.setTauxTva(tva ? (r.getTauxTva() != null ? r.getTauxTva() : TAUX_TVA_DEFAUT) : null);
        devis.setNote(vide(r.getNote()));

        // Remplacement complet des lignes (orphanRemoval supprime les anciennes)
        devis.getLignes().clear();
        int ordre = 0;
        for (DevisRequest.LigneRequest lr : r.getLignes()) {
            LigneDevisEntity.TypeLigne type = LigneDevisEntity.TypeLigne.PRODUIT;
            if (lr.getTypeLigne() != null && !lr.getTypeLigne().isBlank()) {
                try {
                    type = LigneDevisEntity.TypeLigne.valueOf(lr.getTypeLigne());
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("Type de ligne inconnu : " + lr.getTypeLigne());
                }
            }
            devis.getLignes().add(LigneDevisEntity.builder()
                    .devis(devis)
                    .typeLigne(type)
                    .designation(lr.getDesignation().trim())
                    .description(vide(lr.getDescription()))
                    .quantite(lr.getQuantite())
                    .unite(lr.getUnite() != null && !lr.getUnite().isBlank() ? lr.getUnite() : "pièce")
                    .prixUnitaire(lr.getPrixUnitaire())
                    .remisePourcent(lr.getRemisePourcent() != null ? lr.getRemisePourcent() : BigDecimal.ZERO)
                    .ordre(ordre++)
                    .build());
        }
    }

    /** Devise d'affichage actuelle de la boutique et son taux (1 unité = taux XOF). */
    private record DeviseCourante(String code, double taux) {}

    private DeviseCourante deviseCourante(TenantEntity tenant) {
        String code = tenant != null && tenant.getDevisePreferee() != null ? tenant.getDevisePreferee() : "XOF";
        return new DeviseCourante(code, tauxActuel(code));
    }

    private double tauxActuel(String code) {
        if (code == null || "XOF".equalsIgnoreCase(code)) return 1.0;
        try {
            Double t = deviseService.obtenirDeviseParCode(code).getTauxChange();
            return t != null && t > 0 ? t : 1.0;
        } catch (RuntimeException e) {
            log.warn("[DEVIS] Devise {} introuvable, taux 1 utilisé", code);
            return 1.0;
        }
    }

    /** Taux figé du devis (ou taux actuel de sa devise pour les anciens devis sans taux). */
    private double tauxDe(DevisEntity d) {
        return d.getTauxChange() != null && d.getTauxChange() > 0 ? d.getTauxChange() : tauxActuel(d.getDeviseCode());
    }

    /** Multiplicateur pour passer d'un montant en devise source à la devise cible. */
    private static BigDecimal facteurChange(double tauxSource, double tauxCible) {
        if (tauxSource == tauxCible) return BigDecimal.ONE;
        return BigDecimal.valueOf(tauxSource).divide(BigDecimal.valueOf(tauxCible), 10, RoundingMode.HALF_UP);
    }

    private DevisDto toDto(DevisEntity d) {
        return enDeviseCourante(DevisDto.fromEntity(d, adminDe(d.getTenant())), d, deviseCourante(d.getTenant()));
    }

    /** Montants affichés dans la devise actuelle de la boutique (le devis garde sa devise d'origine en base). */
    private DevisDto enDeviseCourante(DevisDto dto, DevisEntity d, DeviseCourante courante) {
        if (courante.code().equals(d.getDeviseCode())) return dto;
        return dto.convertirPourAffichage(facteurChange(tauxDe(d), courante.taux()), courante.code(), courante.taux());
    }

    private UserEntity adminDe(TenantEntity tenant) {
        return tenant != null
                ? userRepository.findFirstByTenantAndRole(tenant, UserEntity.Role.ADMIN).orElse(null)
                : null;
    }

    private String genererNumero() {
        String prefix = "DEV-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMM")) + "-";
        int maxSeq = devisRepository.findMaxSequenceForPrefix(prefix);
        return prefix + String.format("%04d", maxSeq + 1);
    }

    private static String vide(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    private static String libelle(DevisEntity.Statut s) {
        return switch (s) {
            case BROUILLON -> "brouillon";
            case ENVOYE -> "envoyé";
            case ACCEPTE -> "accepté";
            case REFUSE -> "refusé";
            case EXPIRE -> "expiré";
            case CONVERTI -> "converti";
        };
    }
}
