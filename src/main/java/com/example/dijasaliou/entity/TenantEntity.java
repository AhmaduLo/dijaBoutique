package com.example.dijasaliou.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Entité Tenant (Entreprise)
 *
 * PRINCIPE MULTI-TENANT :
 * - Chaque entreprise qui s'inscrit = 1 TENANT
 * - Toutes les données sont isolées par tenant_id
 * - Garantit que l'Entreprise A ne voit JAMAIS les données de l'Entreprise B
 *
 * SÉCURITÉ :
 * - L'ID du tenant est un UUID (impossible à deviner)
 * - Chaque requête est filtrée automatiquement par tenant_id
 * - Double vérification : JPA Filter + Contrôleurs
 */
@Entity
@Table(name = "tenants", indexes = {
    @Index(name = "idx_tenant_uuid", columnList = "tenant_uuid", unique = true),
    @Index(name = "idx_tenant_actif", columnList = "actif")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@ToString(exclude = {"utilisateurs", "notes"})
@EqualsAndHashCode(exclude = {"utilisateurs", "notes"})
public class TenantEntity {

    /**
     * Durée de l'essai gratuit BUSINESS offert à l'inscription, en jours.
     * Source unique de vérité — utilisée par essaiGratuitValide(), par
     * AuthService (set dateExpiration), par CleanupService (rétrogradation),
     * et par PaymentController (affichage des jours restants).
     */
    public static final int DUREE_ESSAI_JOURS = 30;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * UUID unique pour identifier le tenant
     * Utilisé dans les JWT pour l'isolation des données
     *
     * Pourquoi UUID et pas un Long ?
     * - Impossible à deviner (sécurité)
     * - Universel et unique
     */
    @Column(name = "tenant_uuid", nullable = false, unique = true, length = 36, updatable = false)
    private String tenantUuid;

    @NotBlank(message = "Le nom de l'entreprise est obligatoire")
    @Size(min = 2, max = 100, message = "Le nom doit faire entre 2 et 100 caractères")
    @Column(name = "nom_entreprise", nullable = false, length = 100)
    private String nomEntreprise;

    @NotBlank(message = "Le numéro de téléphone est obligatoire")
    @Column(name = "numero_telephone", nullable = false, length = 20)
    private String numeroTelephone;

    @Column(name = "adresse", length = 255)
    private String adresse;

    @Column(name = "ville", length = 100)
    private String ville;

    @Column(name = "pays", length = 100)
    private String pays;

    /**
     * Numéro NINEA (Sénégal) ou SIRET (France) ou autre identifiant fiscal
     * Ce champ est OPTIONNEL car toutes les entreprises n'ont pas forcément ce numéro
     * lors de leur inscription (en cours de création, micro-entreprise, etc.)
     */
    @Column(name = "ninea_siret", length = 50)
    private String nineaSiret;

    @Column(name = "logo_url", length = 500)
    private String logoUrl;

    /**
     * Texte libre "Conditions et garanties" imprimé en bas de la facture A4.
     * Vide ou null → le bloc n'apparaît pas sur la facture.
     * Édité depuis Paramètres → Entreprise, persiste pour toutes les ventes futures.
     */
    @Column(name = "conditions_garanties", columnDefinition = "TEXT")
    private String conditionsGaranties;

    /**
     * Texte libre "Mentions légales" imprimé en bas de la facture A4, sous les conditions.
     * Pénalités de retard, juridiction compétente, TVA, escompte, etc.
     * Vide ou null → le bloc n'apparaît pas sur la facture.
     */
    @Column(name = "mentions_legales", columnDefinition = "TEXT")
    private String mentionsLegales;

    /**
     * Modèle de facture choisi dans Paramètres → Mes factures (CLASSIQUE, MODERNE, MINIMALISTE,
     * ENTETE, CARNET, WORD, CACHET, DETAILLE, EXCEL, TICKET). Null → CLASSIQUE.
     */
    @Column(name = "modele_facture", length = 30)
    private String modeleFacture;

    /** Couleur principale du modèle de facture (#RRGGBB). Null → couleur par défaut du modèle. */
    @Column(name = "couleur_facture", length = 9)
    private String couleurFacture;

    /** Devise préférée de cette boutique (code ISO ex: XOF, EUR, USD). Chaque boutique a la sienne. */
    @Column(name = "devise_preferee", length = 10)
    @Builder.Default
    private String devisePreferee = "XOF";

    /**
     * Fuseau horaire IANA du tenant (ex: "Africa/Dakar", "Europe/Paris").
     * Utilisé pour toutes les dates métier server-side : activation caisse,
     * transferts, mouvements manuels, paiements crédit.
     *
     * Défaut : "Africa/Dakar" (Sénégal UTC+0, couvre toute l'Afrique de l'Ouest).
     */
    @Column(name = "timezone", nullable = false, length = 64)
    @Builder.Default
    private String timezone = "Africa/Dakar";

    /**
     * Permet de désactiver un tenant temporairement (suspension réversible)
     * Si actif = false, l'entreprise ne peut plus se connecter
     */
    @Column(name = "actif", nullable = false)
    @Builder.Default
    private Boolean actif = true;

    /**
     * Suppression définitive (irréversible depuis l'interface)
     * Les données restent en base mais le compte est inaccessible
     */
    @Column(name = "deleted", nullable = false)
    @Builder.Default
    private Boolean deleted = false;

    @Column(name = "date_suppression")
    private LocalDateTime dateSuppression;

    @CreationTimestamp
    @Column(name = "date_creation", nullable = false, updatable = false)
    private LocalDateTime dateCreation;

    /**
     * ESSAI GRATUIT : Date de début de l'essai gratuit (durée = DUREE_ESSAI_JOURS)
     * Automatiquement définie lors de l'inscription
     */
    @Column(name = "date_debut_essai")
    private LocalDateTime dateDebutEssai;

    /**
     * ESSAI GRATUIT : Indique si l'essai gratuit a été utilisé
     * Une fois l'essai utilisé, l'utilisateur doit payer pour accéder au site
     */
    @Column(name = "essai_utilise", nullable = false)
    @Builder.Default
    private Boolean essaiUtilise = false;

    /** Dernier numéro de facture attribué (null → pas encore initialisé). */
    @Column(name = "compteur_facture")
    private Long compteurFacture;

    /** Signature de la boutique imprimée sur ses factures et devis (voir SignatureEntity). */
    @Column(name = "signature_facture_id", length = 36)
    private String signatureFactureId;

    @Column(name = "date_expiration")
    private LocalDateTime dateExpiration;

    /**
     * Plan de l'entreprise (pour future facturation SaaS)
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "plan", nullable = false, length = 20)
    @Builder.Default
    private Plan plan = Plan.GRATUIT;

    /**
     * Relation One-to-Many avec UserEntity
     * Un tenant (entreprise) peut avoir plusieurs utilisateurs
     */
    @Column(name = "source_acquisition", length = 100)
    private String sourceAcquisition;

    @OneToMany(mappedBy = "tenant", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @Builder.Default
    @JsonIgnore
    private List<UserEntity> utilisateurs = new ArrayList<>();

    @OneToMany(mappedBy = "tenant", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @Builder.Default
    @JsonIgnore
    private List<NoteInterne> notes = new ArrayList<>();

    /**
     * Enum pour les plans de paiement
     *
     * PLAN GRATUIT : État initial après inscription - PAIEMENT REQUIS pour accéder
     * PLAN BASIC : 5000 CFA / mois
     *   - Gérer ventes, stock, achats, dépenses, contact
     *   - 3 utilisateurs (admin + 2 employés)
     *   - Dashboard de base
     *   - Rapports PDF mensuels
     */
    public enum Plan {
        GRATUIT("Plan Gratuit", "Paiement requis - Aucun accès aux fonctionnalités", 0, 0, 0, false),
        /**
         * Plus proposé à la vente (retiré de GET /payment/plans) : les boutiques déjà en
         * Starter le gardent jusqu'à la fin de leur abonnement, puis choisissent Pro ou
         * Business. À supprimer une fois qu'aucune boutique n'est plus en Starter.
         */
        STARTER("Plan Starter", "Gestion complète boutique - 3 utilisateurs", 9.99, 5000, 3, true),
        PRO("Plan Pro", "Pour moyennes entreprises", 29.99, 5000, 5, true),
        BUSINESS("Plan Business", "Pour grandes entreprises", 99.99, 10000, 20, true);

        private final String libelle;
        private final String description;
        private final double prixEuro;
        private final double prixCFA;
        private final int maxUtilisateurs;
        private final boolean accesFonctionnalites;

        Plan(String libelle, String description, double prixEuro, double prixCFA, int maxUtilisateurs, boolean accesFonctionnalites) {
            this.libelle = libelle;
            this.description = description;
            this.prixEuro = prixEuro;
            this.prixCFA = prixCFA;
            this.maxUtilisateurs = maxUtilisateurs;
            this.accesFonctionnalites = accesFonctionnalites;
        }

        public String getLibelle() {
            return libelle;
        }

        public String getDescription() {
            return description;
        }

        public double getPrixEuro() {
            return prixEuro;
        }

        public double getPrixCFA() {
            return prixCFA;
        }

        public int getMaxUtilisateurs() {
            return maxUtilisateurs;
        }

        public boolean isAccesFonctionnalites() {
            return accesFonctionnalites;
        }

        /**
         * Vérifie si c'est un plan payant
         */
        public boolean isPayant() {
            return this != GRATUIT;
        }
    }

    /**
     * Génère automatiquement l'UUID avant la persistance
     */
    @PrePersist
    protected void onCreate() {
        if (this.tenantUuid == null) {
            this.tenantUuid = UUID.randomUUID().toString();
        }

        // Nettoyer les champs
        if (this.nomEntreprise != null) {
            this.nomEntreprise = this.nomEntreprise.trim();
        }
        if (this.numeroTelephone != null) {
            this.numeroTelephone = this.numeroTelephone.trim();
        }
    }

    /**
     * Vérifie si le tenant est actif et non expiré
     */
    public boolean estValide() {
        if (!actif) {
            return false;
        }

        if (dateExpiration != null) {
            return LocalDateTime.now().isBefore(dateExpiration);
        }

        return true;
    }

    /**
     * Vérifie si l'essai gratuit (durée = {@link #DUREE_ESSAI_JOURS}) est encore valide
     *
     * @return true si l'essai est encore valide, false sinon
     */
    public boolean essaiGratuitValide() {
        // Si l'essai n'a jamais été démarré
        if (dateDebutEssai == null) {
            return false;
        }

        // Si l'essai a déjà été marqué comme utilisé
        if (essaiUtilise != null && essaiUtilise) {
            return false;
        }

        // Date de fin = début + DUREE_ESSAI_JOURS
        LocalDateTime dateFinEssai = dateDebutEssai.plusDays(DUREE_ESSAI_JOURS);

        // Vérifier si on est encore dans la période d'essai
        return LocalDateTime.now().isBefore(dateFinEssai);
    }

    /**
     * Vérifie si le tenant peut accéder au site
     * Soit il a un abonnement payé valide, soit il est dans la période d'essai gratuit
     *
     * @return true si l'accès est autorisé, false sinon
     */
    public boolean peutAccederAuSite() {
        if (!actif) {
            return false;
        }

        // Si l'essai gratuit est encore valide, autoriser l'accès
        if (essaiGratuitValide()) {
            return true;
        }

        // Sinon, vérifier si un abonnement payé est actif
        if (plan == Plan.GRATUIT) {
            return false; // Plan gratuit sans essai valide = pas d'accès
        }

        // Pour les plans payants, vérifier la date d'expiration
        if (dateExpiration != null) {
            return LocalDateTime.now().isBefore(dateExpiration);
        }

        return false;
    }

    /**
     * Méthode utilitaire pour ajouter un utilisateur
     */
    public void ajouterUtilisateur(UserEntity user) {
        utilisateurs.add(user);
        user.setTenant(this);
    }

    /**
     * Méthode utilitaire pour retirer un utilisateur
     */
    public void retirerUtilisateur(UserEntity user) {
        utilisateurs.remove(user);
        user.setTenant(null);
    }
}
