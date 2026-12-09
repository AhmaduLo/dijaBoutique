package com.example.dijasaliou.service;

import com.example.dijasaliou.dto.AchatDto;
import com.example.dijasaliou.dto.PagedResponse;
import com.example.dijasaliou.dto.SeuilMontantConfig;
import com.example.dijasaliou.dto.StockDto;
import com.example.dijasaliou.entity.AchatEntity;
import com.example.dijasaliou.entity.TenantEntity;
import com.example.dijasaliou.entity.UserEntity;
import com.example.dijasaliou.entity.UserNotificationType;
import com.example.dijasaliou.exception.ConflictException;
import com.example.dijasaliou.repository.AchatRepository;
import com.example.dijasaliou.repository.ProductionRepository;
import com.example.dijasaliou.repository.UserRepository;
import com.example.dijasaliou.repository.VenteLotConsommationRepository;
import com.example.dijasaliou.repository.VenteRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import com.example.dijasaliou.entity.DeviseEntity;

/**
 * Service pour la logique métier des achats
 *
 * @Service : Dit à Spring que c'est un service
 * Spring va créer automatiquement une instance (injection de dépendances)
 */
@Service
@Slf4j
public class AchatService {

    // Le repository pour accéder à la base
    private final AchatRepository achatRepository;

    // MULTI-TENANT : Service pour récupérer le tenant actuel
    private final TenantService tenantService;

    private final StockService stockService;

    private final VenteRepository venteRepository;

    private final DeviseService deviseService;

    /**
     * Constructeur
     * Spring injecte automatiquement achatRepository, tenantService, stockService, venteRepository et deviseService
     */
    private final ProduitReferenceService produitReferenceService;
    private final ArchiveStockService archiveStockService;
    private final UserPushNotificationService userPushService;
    private final UserNotificationPreferenceService prefService;
    private final UserRepository userRepository;
    private final VenteLotConsommationRepository venteLotConsommationRepository;
    private final ProductionRepository productionRepository;

    public AchatService(AchatRepository achatRepository, TenantService tenantService,
                        StockService stockService, VenteRepository venteRepository,
                        DeviseService deviseService,
                        ProduitReferenceService produitReferenceService,
                        ArchiveStockService archiveStockService,
                        UserPushNotificationService userPushService,
                        UserNotificationPreferenceService prefService,
                        UserRepository userRepository,
                        VenteLotConsommationRepository venteLotConsommationRepository,
                        ProductionRepository productionRepository) {
        this.achatRepository = achatRepository;
        this.tenantService = tenantService;
        this.stockService = stockService;
        this.venteRepository = venteRepository;
        this.deviseService = deviseService;
        this.produitReferenceService = produitReferenceService;
        this.archiveStockService = archiveStockService;
        this.userPushService = userPushService;
        this.prefService = prefService;
        this.userRepository = userRepository;
        this.venteLotConsommationRepository = venteLotConsommationRepository;
        this.productionRepository = productionRepository;
    }

    /**
     * Récupérer tous les achats du tenant courant
     */
    @Transactional(readOnly = true)
    public List<AchatEntity> obtenirTousLesAchats() {
        return achatRepository.findAllByTenant(tenantService.getCurrentTenant());
    }

    /**
     * Récupérer les achats paginés avec recherche optionnelle et filtre de dates
     */
    @Transactional(readOnly = true)
    public PagedResponse<AchatDto> obtenirAchatsPagines(int page, int size, String search, LocalDate dateDebut, LocalDate dateFin) {
        PageRequest pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "dateAchat"));
        String searchParam = (search != null && !search.isBlank()) ? search : null;
        String tenantUuid = tenantService.getCurrentTenant().getTenantUuid();
        LocalDateTime debutDt = (dateDebut != null) ? dateDebut.atStartOfDay() : null;
        LocalDateTime finDt = (dateFin != null) ? dateFin.atTime(LocalTime.MAX) : null;
        Page<AchatEntity> achatsPage = achatRepository.findAllWithSearch(tenantUuid, searchParam, debutDt, finDt, pageable);
        Page<AchatDto> dtoPage = achatsPage.map(AchatDto::fromEntity);
        return PagedResponse.from(dtoPage);
    }

    /**
     * Récupérer un achat par son ID
     */
    @Transactional(readOnly = true)
    public AchatEntity obtenirAchatParId(String id) {
        AchatEntity achat = achatRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Achat non trouvé avec l'ID : " + id));
        // findById n'applique pas le filtre tenant : on vérifie la boutique explicitement
        if (achat.getTenant() == null
                || !achat.getTenant().getTenantUuid().equals(tenantService.getCurrentTenant().getTenantUuid())) {
            throw new SecurityException("Accès refusé : cette ressource ne vous appartient pas");
        }
        return achat;
    }

    /**
     * MÉTHODE 2 : Créer un nouvel achat
     * AVEC LOGIQUE MÉTIER :
     * - Validation des données
     * - Calcul du prix total
     * - Vérifications métier
     * - MULTI-TENANT : Assignation automatique du tenant
     */
    public AchatEntity creerAchat(AchatEntity achat, UserEntity utilisateur) {

        // 1. VALIDATION : Vérifier que les données sont correctes
        validerAchat(achat);

        // 2. LOGIQUE : Associer l'utilisateur
        achat.setUtilisateur(utilisateur);

        // 3. MULTI-TENANT : Assigner le tenant actuel (CRUCIAL!)
        TenantEntity tenant = tenantService.getCurrentTenant();
        achat.setTenant(tenant);

        // 3b. DEVISE : Stocker la devise active du tenant + son taux au moment de la saisie
        String codeDevise = (tenant.getDevisePreferee() != null) ? tenant.getDevisePreferee() : "XOF";
        try {
            DeviseEntity devise = deviseService.obtenirDeviseParCode(codeDevise);
            achat.setDeviseCode(devise.getCode());
            achat.setTauxChangeApplique(devise.getTauxChange());
        } catch (RuntimeException e) {
            achat.setDeviseCode("XOF");
            achat.setTauxChangeApplique(1.0);
        }

        // 4. CODE-BARRE : Nettoyer si présent
        if (achat.getCodeBarre() != null) {
            achat.setCodeBarre(achat.getCodeBarre().trim());
            if (achat.getCodeBarre().isEmpty()) {
                achat.setCodeBarre(null);
            }
        }

        // 5. DATE : Utiliser la date fournie par le frontend ; fallback = maintenant
        if (achat.getDateAchat() == null) {
            achat.setDateAchat(LocalDateTime.now());
        }

        // 6. LOGIQUE : Calculer le prix total (si pas fait)
        if (achat.getPrixTotal() == null) {
            achat.calculerPrixTotal();
        }

        // 7. SAUVEGARDE : Enregistrer en base
        AchatEntity saved = achatRepository.save(achat);
        stockService.invalidateStockCache(saved.getTenant().getTenantUuid());

        // 8. DÉSARCHIVAGE : Si le produit était archivé, le désarchiver
        try {
            archiveStockService.desarchiverSiNecessaire(saved.getTenant(), saved.getNomProduit());
        } catch (Exception e) {
            // Ne pas bloquer l'achat
        }

        // 9. CONTRIBUTION : Si code-barre présent, copier dans la base partagée
        if (saved.getCodeBarre() != null && !saved.getCodeBarre().isBlank()) {
            try {
                produitReferenceService.contribuer(
                        saved.getCodeBarre(),
                        saved.getNomProduit(),
                        saved.getPhotoUrl(),
                        achat.getCategorie(),
                        saved.getTenant().getNomEntreprise()
                );
            } catch (Exception e) {
                // Ne pas bloquer l'achat si la contribution échoue
            }
        }

        // 10. NOTIFICATION PUSH — ACHAT_EMPLOYE si l'auteur n'est pas ADMIN
        try {
            envoyerNotifAchatEmploye(saved, utilisateur);
        } catch (Exception e) {
            log.warn("[ACHAT_NOTIF] Echec envoi notif pour achat {} : {}", saved.getId(), e.getMessage());
        }

        return saved;
    }

    /**
     * Notifie l'admin quand un achat est saisi par un employé (non-ADMIN),
     * au-dessus du seuil configuré. Contrôle interne : le patron sait
     * quand ses gérants passent commande chez les fournisseurs.
     */
    private void envoyerNotifAchatEmploye(AchatEntity achat, UserEntity auteur) {
        if (auteur == null || auteur.getRole() == UserEntity.Role.ADMIN) return;
        TenantEntity tenant = achat.getTenant();
        if (tenant == null) return;

        UserEntity admin = userRepository.findFirstByTenantAndRole(tenant, UserEntity.Role.ADMIN).orElse(null);
        if (admin == null) return;

        BigDecimal montant = achat.getPrixTotal() != null ? achat.getPrixTotal() : BigDecimal.ZERO;
        SeuilMontantConfig cfg = prefService.getSeuilMontantConfig(admin, UserNotificationType.ACHAT_EMPLOYE);
        if (montant.compareTo(cfg.seuilMontant()) < 0) return;

        String montantFmt = String.format("%,d", montant.longValue()).replace(',', ' ');
        String title = "Achat par " + auteur.getPrenom();
        String fournisseurLabel = achat.getFournisseur() != null && !achat.getFournisseur().isBlank()
                ? " chez " + achat.getFournisseur()
                : "";
        String body = auteur.getPrenom() + " " + auteur.getNom() + " vient d'enregistrer "
                + achat.getNomProduit() + fournisseurLabel + " pour " + montantFmt + " CFA.";
        userPushService.notifyUser(admin, UserNotificationType.ACHAT_EMPLOYE, title, body, "/achats");
    }

    /**
     * MÉTHODE PRIVÉE : Validation métier
     *
     * Cette méthode vérifie les règles métier
     */
    private void validerAchat(AchatEntity achat) {
        // Règle 1 : Quantité doit être > 0
        if (achat.getQuantite() == null || achat.getQuantite() <= 0) {
            throw new IllegalArgumentException("La quantité doit être supérieure à 0");
        }
        // Règle 2 : Prix unitaire >= 0 — 0 est autorisé (marchandise reçue gratuitement :
        // don, échantillon, cadeau fournisseur…)
        if (achat.getPrixUnitaire() == null ||
                achat.getPrixUnitaire().compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Le prix unitaire ne peut pas être négatif");
        }

        // Règle 3 : Nom du produit obligatoire
        if (achat.getNomProduit() == null || achat.getNomProduit().trim().isEmpty()) {
            throw new IllegalArgumentException("Le nom du produit est obligatoire");
        }
    }

    /**
     * Modifier un achat existant
     */
    public AchatEntity modifierAchat(String id, AchatEntity achatModifie) {
        // 1. Vérifier que l'achat existe
        AchatEntity achatExistant = obtenirAchatParId(id);

        // 2. SÉCURITÉ : Vérifier que l'achat appartient au tenant actuel (double sécurité)
        TenantEntity tenantActuel = tenantService.getCurrentTenant();
        if (!achatExistant.getTenant().getTenantUuid().equals(tenantActuel.getTenantUuid())) {
            throw new SecurityException("Accès refusé : cette ressource ne vous appartient pas");
        }

        // 3. Valider les nouvelles données
        validerAchat(achatModifie);

        // 4. Vérifier que la réduction de quantité ne rend pas le stock négatif
        boolean memeProduit = achatExistant.getNomProduit().equalsIgnoreCase(achatModifie.getNomProduit());
        if (memeProduit && achatModifie.getQuantite() < achatExistant.getQuantite()) {
            Double reduction = achatExistant.getQuantite() - achatModifie.getQuantite();
            try {
                StockDto stock = stockService.obtenirStockParNomProduit(achatExistant.getNomProduit());
                if (stock.getStockDisponible() - reduction < 0) {
                    throw new IllegalArgumentException(
                            String.format("Impossible de réduire la quantité : stock disponible %.2f, réduction demandée %.2f",
                                    stock.getStockDisponible(), reduction));
                }
            } catch (RuntimeException e) {
                if (e instanceof IllegalArgumentException) throw e;
                // Produit non trouvé → pas de ventes → réduction toujours safe
            }
        }

        // 5. Mettre à jour les champs
        achatExistant.setQuantite(achatModifie.getQuantite());
        achatExistant.setNomProduit(achatModifie.getNomProduit());
        achatExistant.setPrixUnitaire(achatModifie.getPrixUnitaire());
        achatExistant.setPrixVenteSuggere(achatModifie.getPrixVenteSuggere());
        achatExistant.setFournisseur(achatModifie.getFournisseur());
        achatExistant.setUtilisateur(achatModifie.getUtilisateur());
        achatExistant.setPhotoUrl(achatModifie.getPhotoUrl());
        achatExistant.setUnite(achatModifie.getUnite());
        achatExistant.setCategorie(achatModifie.getCategorie());
        achatExistant.setDescription(achatModifie.getDescription());
        if (achatModifie.getDateAchat() != null) {
            achatExistant.setDateAchat(achatModifie.getDateAchat());
        }
        // Caisse multi-comptes : le mode reçu remplace toujours l'ancien. null = "Aucun"
        // (n'impacte aucun compte) — les deux appelants (formulaire d'achat, modification
        // de production) envoient toujours le mode voulu, null compris ; ignorer null
        // empêchait de repasser un achat d'un compte à "Aucun".
        achatExistant.setModePaiement(achatModifie.getModePaiement());

        // NOTE : On ne modifie PAS le tenant pour des raisons de sécurité
        // Le tenant est défini à la création et ne change jamais

        // 5. Recalculer le prix total
        achatExistant.calculerPrixTotal();

        // 6. Sauvegarder + invalider le cache tenant
        AchatEntity saved = achatRepository.save(achatExistant);
        stockService.invalidateStockCache(saved.getTenant().getTenantUuid());
        return saved;
    }

    /**
     * Supprimer un achat
     */
    @Transactional
    public void supprimerAchat(String id) {
        // 1. Récupérer l'achat existant
        AchatEntity achatExistant = obtenirAchatParId(id);

        // 2. SÉCURITÉ : Vérifier que l'achat appartient au tenant actuel (double sécurité)
        TenantEntity tenantActuel = tenantService.getCurrentTenant();
        if (!achatExistant.getTenant().getTenantUuid().equals(tenantActuel.getTenantUuid())) {
            throw new SecurityException("Accès refusé : cette ressource ne vous appartient pas");
        }

        // 3. Bloquer seulement si la suppression rendrait le stock négatif
        String nomProduit = achatExistant.getNomProduit();
        Double quantiteAchatSupprime = achatExistant.getQuantite() != null ? achatExistant.getQuantite() : 0.0;

        Double totalAchats = achatRepository.sumQuantiteByNomProduitAndTenant(nomProduit, tenantActuel);
        if (totalAchats == null) totalAchats = 0.0;

        var ventesExistantes = venteRepository.findByNomProduitAndTenant(nomProduit, tenantActuel);
        Double totalVentes = ventesExistantes.stream()
                .mapToDouble(v -> v.getQuantite() != null ? v.getQuantite() : 0.0)
                .sum();

        Double stockApresSupp = (totalAchats - quantiteAchatSupprime) - totalVentes;

        if (stockApresSupp < 0) {
            throw new ConflictException(
                    "Impossible de supprimer cet achat : le stock de \"" + nomProduit + "\" " +
                    "deviendrait négatif (" + String.format("%.0f", stockApresSupp) + "). " +
                    "Il y a " + String.format("%.0f", totalVentes) + " vente(s) pour ce produit.");
        }

        // 3bis. Bloquer si CE lot précis a déjà été consommé par le FIFO (vente_lot_consommation).
        // Le calcul agrégé ci-dessus porte sur le produit dans son ensemble ; il ne suffit pas à
        // garantir que ce lot spécifique est libre — sans ce garde-fou, la suppression finit en
        // violation de contrainte FK (vente_lot_consommation.achat_id est en ON DELETE RESTRICT).
        if (venteLotConsommationRepository.existsByAchatId(id)) {
            throw new ConflictException(
                    "Impossible de supprimer cet achat : il a déjà été (au moins partiellement) vendu. " +
                    "Annulez d'abord les ventes concernées.");
        }

        // 3ter. Si ce lot vient d'une production, supprimer d'abord l'enregistrement de
        // production (+ ses ingrédients, via cascade JPA orphanRemoval) — NE PAS compter sur
        // la cascade SQL de la contrainte FK : spring.jpa.hibernate.ddl-auto=update peut avoir
        // recréé la contrainte sans respecter le ON DELETE CASCADE défini dans la migration,
        // ce qui ferait échouer la suppression de l'achat avec une violation de contrainte.
        productionRepository.findByAchat_IdAndTenant(id, tenantActuel)
                .ifPresent(productionRepository::delete);

        // 4. Supprimer + invalider le cache tenant
        achatRepository.deleteById(id);
        stockService.invalidateStockCache(tenantActuel.getTenantUuid());
    }

    /**
     * Récupérer les achats d'un utilisateur
     */
    @Transactional(readOnly = true)
    public List<AchatEntity> obtenirAchatsParUtilisateur(UserEntity utilisateur) {
        return achatRepository.findByUtilisateur(utilisateur);
    }


    /**
     * Récupérer les achats d'une période
     */
    @Transactional(readOnly = true)
    public List<AchatEntity> obtenirAchatsParPeriode(LocalDate debut, LocalDate fin) {
        return achatRepository.findByDateAchatBetween(debut.atStartOfDay(), fin.atTime(LocalTime.MAX));
    }

    /**
     * Calculer le total des achats d'une période
     *
     * LOGIQUE MÉTIER : Parcourir tous les achats et additionner
     */
    @Transactional(readOnly = true)
    public BigDecimal calculerTotalAchats(LocalDate debut, LocalDate fin) {
        List<AchatEntity> achats = obtenirAchatsParPeriode(debut, fin);

        // Additionner tous les prix totaux
        return achats.stream()
                .map(AchatEntity::getPrixTotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * Récupérer tous les produits avec leurs prix de vente suggérés
     * Cette méthode est utilisée pour permettre aux utilisateurs de type USER
     * de créer des ventes avec des prix pré-remplis, sans avoir accès aux
     * informations sensibles des achats (prix d'achat, fournisseur, etc.)
     *
     * @return Liste des achats avec uniquement les infos nécessaires pour la vente
     */
    @Transactional(readOnly = true)
    public List<AchatEntity> obtenirProduitsAvecPrixVente() {
        return achatRepository.findAllByTenant(tenantService.getCurrentTenant());
    }

    /**
     * Retourne la liste des fournisseurs distincts pour le tenant courant.
     * Alimente l'autocomplétion côté frontend dans le formulaire d'achat.
     */
    @Transactional(readOnly = true)
    public List<String> obtenirFournisseursDistincts() {
        return achatRepository.findDistinctFournisseursByTenant(tenantService.getCurrentTenant());
    }

}
