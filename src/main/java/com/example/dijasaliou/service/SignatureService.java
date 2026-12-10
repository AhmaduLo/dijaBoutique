package com.example.dijasaliou.service;

import com.example.dijasaliou.entity.DevisEntity;
import com.example.dijasaliou.entity.SignatureEntity;
import com.example.dijasaliou.entity.TenantEntity;
import com.example.dijasaliou.entity.VenteEntity;
import com.example.dijasaliou.repository.DevisRepository;
import com.example.dijasaliou.repository.SignatureRepository;
import com.example.dijasaliou.repository.TenantRepository;
import com.example.dijasaliou.repository.VenteRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Signatures dessinées dans l'application :
 * - celle de la boutique (Paramètres → Mes factures), imprimée sur toutes ses factures et devis ;
 * - celle du client, posée sur une vente (facture) ou sur un devis (bon pour accord).
 */
@Service
@Slf4j
public class SignatureService {

    /** Une signature fait en général 5 à 40 Ko : 300 Ko laisse de la marge sans permettre d'abus. */
    static final int TAILLE_MAX = 300_000;
    private static final String PREFIXE = "data:image/png;base64,";
    private static final Pattern FORMAT = Pattern.compile("^data:image/png;base64,[A-Za-z0-9+/]+={0,2}$");
    private static final byte[] ENTETE_PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

    private final SignatureRepository signatureRepository;
    private final TenantRepository tenantRepository;
    private final VenteRepository venteRepository;
    private final DevisRepository devisRepository;
    private final TenantService tenantService;

    public SignatureService(SignatureRepository signatureRepository, TenantRepository tenantRepository,
                            VenteRepository venteRepository, DevisRepository devisRepository,
                            TenantService tenantService) {
        this.signatureRepository = signatureRepository;
        this.tenantRepository = tenantRepository;
        this.venteRepository = venteRepository;
        this.devisRepository = devisRepository;
        this.tenantService = tenantService;
    }

    /** Vérifie qu'il s'agit bien d'une image PNG en data URL, de taille raisonnable. */
    static void valider(String image) {
        if (image == null || image.isBlank()) {
            throw new IllegalArgumentException("La signature est vide.");
        }
        if (image.length() > TAILLE_MAX) {
            throw new IllegalArgumentException("La signature est trop volumineuse.");
        }
        if (!FORMAT.matcher(image).matches()) {
            throw new IllegalArgumentException("Format de signature invalide (image PNG attendue).");
        }
        byte[] octets;
        try {
            octets = Base64.getDecoder().decode(image.substring(PREFIXE.length()));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Format de signature invalide (image PNG attendue).");
        }
        if (octets.length < ENTETE_PNG.length) {
            throw new IllegalArgumentException("Format de signature invalide (image PNG attendue).");
        }
        for (int i = 0; i < ENTETE_PNG.length; i++) {
            if (octets[i] != ENTETE_PNG[i]) {
                throw new IllegalArgumentException("Format de signature invalide (image PNG attendue).");
            }
        }
    }

    // ==================== BOUTIQUE ====================

    /** Signature de la boutique courante, ou null. */
    @Transactional(readOnly = true)
    public String signatureBoutique() {
        TenantEntity tenant = tenantService.getCurrentTenant();
        return image(tenant.getSignatureFactureId(), tenant);
    }

    /** Enregistre (ou retire, si vide) la signature de la boutique courante. */
    @Transactional
    public void definirSignatureBoutique(String image) {
        TenantEntity tenant = tenantRepository.findById(tenantService.getCurrentTenant().getId())
                .orElseThrow(() -> new IllegalStateException("Tenant introuvable"));
        String ancienne = tenant.getSignatureFactureId();

        if (image == null || image.isBlank()) {
            tenant.setSignatureFactureId(null);
        } else {
            valider(image);
            tenant.setSignatureFactureId(creer(tenant, SignatureEntity.Type.BOUTIQUE, image).getId());
        }
        tenantRepository.save(tenant);
        supprimer(ancienne, tenant);
        log.info("[SIGNATURE] Signature de la boutique {} {}", tenant.getTenantUuid(),
                tenant.getSignatureFactureId() == null ? "retirée" : "enregistrée");
    }

    // ==================== VENTES ====================

    /** Le client signe une vente : la signature est posée sur tous les articles du panier. */
    @Transactional
    public void signerVentes(List<String> venteIds, String image) {
        valider(image);
        TenantEntity tenant = tenantService.getCurrentTenant();
        List<VenteEntity> ventes = ventesDeLaBoutique(venteIds, tenant);

        List<String> anciennes = ventes.stream().map(VenteEntity::getSignatureClientId)
                .filter(Objects::nonNull).distinct().toList();
        String id = creer(tenant, SignatureEntity.Type.CLIENT, image).getId();
        ventes.forEach(v -> v.setSignatureClientId(id));
        venteRepository.saveAll(ventes);
        // Une ancienne signature reste si un autre article du panier (hors liste) l'utilise encore
        anciennes.forEach(a -> {
            if (!venteRepository.existsBySignatureClientId(a)) supprimer(a, tenant);
        });
    }

    /** Signature du client sur une vente (le premier article signé du panier), ou null. */
    @Transactional(readOnly = true)
    public String signatureDeVentes(List<String> venteIds) {
        TenantEntity tenant = tenantService.getCurrentTenant();
        return ventesDeLaBoutique(venteIds, tenant).stream()
                .map(VenteEntity::getSignatureClientId)
                .filter(Objects::nonNull)
                .findFirst()
                .map(id -> image(id, tenant))
                .orElse(null);
    }

    // ==================== DEVIS ====================

    /**
     * Le client signe le devis (bon pour accord). Un devis en brouillon ou envoyé
     * passe alors au statut « accepté » ; un devis refusé ne peut pas être signé.
     */
    @Transactional
    public void signerDevis(String devisId, String image) {
        valider(image);
        TenantEntity tenant = tenantService.getCurrentTenant();
        DevisEntity devis = devisDeLaBoutique(devisId, tenant);
        if (devis.getStatut() == DevisEntity.Statut.REFUSE) {
            throw new IllegalStateException("Ce devis a été refusé : il ne peut pas être signé.");
        }
        String ancienne = devis.getSignatureClientId();
        devis.setSignatureClientId(creer(tenant, SignatureEntity.Type.CLIENT, image).getId());
        if (devis.getStatut() == DevisEntity.Statut.BROUILLON || devis.getStatut() == DevisEntity.Statut.ENVOYE) {
            devis.setStatut(DevisEntity.Statut.ACCEPTE);
        }
        devisRepository.save(devis);
        supprimer(ancienne, tenant);
        log.info("[SIGNATURE] Devis {} signé par le client", devis.getNumeroDevis());
    }

    @Transactional(readOnly = true)
    public String signatureDevis(String devisId) {
        TenantEntity tenant = tenantService.getCurrentTenant();
        return image(devisDeLaBoutique(devisId, tenant).getSignatureClientId(), tenant);
    }

    // ==================== PRIVÉ ====================

    private SignatureEntity creer(TenantEntity tenant, SignatureEntity.Type type, String image) {
        return signatureRepository.save(SignatureEntity.builder()
                .tenant(tenant)
                .type(type)
                .image(image)
                .dateSignature(tenantService.nowInTenantTz())
                .build());
    }

    /** Image d'une signature de la boutique (jamais celle d'une autre boutique). */
    private String image(String signatureId, TenantEntity tenant) {
        if (signatureId == null) return null;
        return signatureRepository.findByIdAndTenant_Id(signatureId, tenant.getId())
                .map(SignatureEntity::getImage)
                .orElse(null);
    }

    private void supprimer(String signatureId, TenantEntity tenant) {
        if (signatureId == null) return;
        signatureRepository.findByIdAndTenant_Id(signatureId, tenant.getId())
                .ifPresent(signatureRepository::delete);
    }

    private List<VenteEntity> ventesDeLaBoutique(List<String> venteIds, TenantEntity tenant) {
        if (venteIds == null || venteIds.isEmpty() || venteIds.size() > 500) {
            throw new IllegalArgumentException("Liste de ventes invalide");
        }
        List<String> ids = venteIds.stream().distinct().toList();
        List<VenteEntity> ventes = venteRepository.findAllById(ids);
        if (ventes.size() != ids.size()) {
            throw new IllegalArgumentException("Vente introuvable");
        }
        // findAllById n'applique pas le filtre tenant : on vérifie la boutique explicitement
        for (VenteEntity v : ventes) {
            if (v.getTenant() == null || !tenant.getId().equals(v.getTenant().getId())) {
                throw new SecurityException("Accès refusé : cette ressource ne vous appartient pas");
            }
        }
        return ventes;
    }

    private DevisEntity devisDeLaBoutique(String devisId, TenantEntity tenant) {
        return devisRepository.findByIdAndTenant_Id(devisId, tenant.getId())
                .orElseThrow(() -> new IllegalArgumentException("Devis introuvable."));
    }
}
