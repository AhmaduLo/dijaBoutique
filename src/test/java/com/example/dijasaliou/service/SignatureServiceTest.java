package com.example.dijasaliou.service;

import com.example.dijasaliou.entity.DevisEntity;
import com.example.dijasaliou.entity.SignatureEntity;
import com.example.dijasaliou.entity.TenantEntity;
import com.example.dijasaliou.entity.VenteEntity;
import com.example.dijasaliou.repository.DevisRepository;
import com.example.dijasaliou.repository.SignatureRepository;
import com.example.dijasaliou.repository.TenantRepository;
import com.example.dijasaliou.repository.VenteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("SignatureService")
class SignatureServiceTest {

    @Mock private SignatureRepository signatureRepository;
    @Mock private TenantRepository tenantRepository;
    @Mock private VenteRepository venteRepository;
    @Mock private DevisRepository devisRepository;
    @Mock private TenantService tenantService;

    @InjectMocks private SignatureService service;

    /** Plus petit PNG valide (1 × 1 px transparent). */
    private static final String PNG = "data:image/png;base64,"
            + "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==";

    private TenantEntity boutique;
    private TenantEntity autreBoutique;

    @BeforeEach
    void setUp() {
        boutique = new TenantEntity();
        boutique.setId(1L);
        autreBoutique = new TenantEntity();
        autreBoutique.setId(2L);
    }

    private void boutiqueCourante() {
        lenient().when(tenantService.getCurrentTenant()).thenReturn(boutique);
        lenient().when(tenantService.nowInTenantTz()).thenReturn(LocalDateTime.of(2026, 12, 10, 10, 0));
        lenient().when(signatureRepository.save(any())).thenAnswer(inv -> {
            SignatureEntity s = inv.getArgument(0);
            s.setId("sig-nouvelle");
            return s;
        });
    }

    private VenteEntity vente(String id, TenantEntity tenant, String signatureId) {
        VenteEntity v = new VenteEntity();
        v.setId(id);
        v.setTenant(tenant);
        v.setSignatureClientId(signatureId);
        return v;
    }

    // ==================== FORMAT ====================

    @Test
    @DisplayName("Une image PNG en data URL est acceptée")
    void pngAccepte() {
        assertThatCode(() -> SignatureService.valider(PNG)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Tout ce qui n'est pas une vraie image PNG est refusé")
    void formatsRefuses() {
        String faussePng = "data:image/png;base64," + Base64.getEncoder().encodeToString("<script>alert(1)</script>".getBytes());
        List<String> refuses = List.of(
                "", "   ",
                "https://exemple.com/signature.png",
                "data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=",
                "data:text/html;base64,PGgxPmhpPC9oMT4=",
                "data:image/png;base64,\"><img src=x onerror=alert(1)>",
                "data:image/png;base64,!!!!",
                faussePng);
        for (String image : refuses) {
            assertThatThrownBy(() -> SignatureService.valider(image))
                    .as(image).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> SignatureService.valider(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Une signature trop volumineuse est refusée")
    void tropGrosse() {
        String enorme = "data:image/png;base64," + "A".repeat(SignatureService.TAILLE_MAX);
        assertThatThrownBy(() -> SignatureService.valider(enorme))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("volumineuse");
    }

    // ==================== BOUTIQUE ====================

    @Test
    @DisplayName("Signature de la boutique : enregistrée, et l'ancienne est supprimée")
    void signatureBoutiqueRemplacee() {
        boutiqueCourante();
        boutique.setSignatureFactureId("sig-ancienne");
        when(tenantRepository.findById(1L)).thenReturn(Optional.of(boutique));
        SignatureEntity ancienne = SignatureEntity.builder().id("sig-ancienne").tenant(boutique).build();
        when(signatureRepository.findByIdAndTenant_Id("sig-ancienne", 1L)).thenReturn(Optional.of(ancienne));

        service.definirSignatureBoutique(PNG);

        assertThat(boutique.getSignatureFactureId()).isEqualTo("sig-nouvelle");
        verify(tenantRepository).save(boutique);
        verify(signatureRepository).delete(ancienne);
    }

    @Test
    @DisplayName("Signature de la boutique vide : elle est retirée")
    void signatureBoutiqueRetiree() {
        boutiqueCourante();
        boutique.setSignatureFactureId("sig-ancienne");
        when(tenantRepository.findById(1L)).thenReturn(Optional.of(boutique));

        service.definirSignatureBoutique("");

        assertThat(boutique.getSignatureFactureId()).isNull();
        verify(signatureRepository, never()).save(any());
    }

    @Test
    @DisplayName("Une signature d'une autre boutique n'est jamais renvoyée")
    void signatureAutreBoutiqueInvisible() {
        boutiqueCourante();
        boutique.setSignatureFactureId("sig-autre");
        when(signatureRepository.findByIdAndTenant_Id("sig-autre", 1L)).thenReturn(Optional.empty());

        assertThat(service.signatureBoutique()).isNull();
    }

    // ==================== VENTES ====================

    @Test
    @DisplayName("Le client signe une vente : tous les articles du panier reçoivent la signature")
    void signerVente() {
        boutiqueCourante();
        VenteEntity a = vente("v1", boutique, null);
        VenteEntity b = vente("v2", boutique, null);
        when(venteRepository.findAllById(List.of("v1", "v2"))).thenReturn(List.of(a, b));

        service.signerVentes(List.of("v1", "v2"), PNG);

        assertThat(a.getSignatureClientId()).isEqualTo("sig-nouvelle");
        assertThat(b.getSignatureClientId()).isEqualTo("sig-nouvelle");
        verify(venteRepository).saveAll(List.of(a, b));
    }

    @Test
    @DisplayName("Signer la vente d'une autre boutique est refusé")
    void signerVenteAutreBoutique() {
        boutiqueCourante();
        when(venteRepository.findAllById(List.of("v1"))).thenReturn(List.of(vente("v1", autreBoutique, null)));

        assertThatThrownBy(() -> service.signerVentes(List.of("v1"), PNG))
                .isInstanceOf(SecurityException.class);
        verify(signatureRepository, never()).save(any());
    }

    @Test
    @DisplayName("Lire la signature d'une vente d'une autre boutique est refusé")
    void lireVenteAutreBoutique() {
        boutiqueCourante();
        when(venteRepository.findAllById(List.of("v1"))).thenReturn(List.of(vente("v1", autreBoutique, "sig-x")));

        assertThatThrownBy(() -> service.signatureDeVentes(List.of("v1")))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    @DisplayName("La signature d'une vente est relue telle quelle")
    void lireSignatureVente() {
        boutiqueCourante();
        when(venteRepository.findAllById(List.of("v1", "v2")))
                .thenReturn(List.of(vente("v1", boutique, null), vente("v2", boutique, "sig-1")));
        when(signatureRepository.findByIdAndTenant_Id("sig-1", 1L))
                .thenReturn(Optional.of(SignatureEntity.builder().id("sig-1").image(PNG).build()));

        assertThat(service.signatureDeVentes(List.of("v1", "v2"))).isEqualTo(PNG);
    }

    @Test
    @DisplayName("Une image invalide est refusée avant toute écriture")
    void signerVenteImageInvalide() {
        assertThatThrownBy(() -> service.signerVentes(List.of("v1"), "data:image/svg+xml;base64,PHN2Zz4="))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(venteRepository, signatureRepository);
    }

    // ==================== DEVIS ====================

    @Test
    @DisplayName("Le client signe un devis envoyé : il passe à « accepté »")
    void signerDevis() {
        boutiqueCourante();
        DevisEntity devis = new DevisEntity();
        devis.setId("d1");
        devis.setStatut(DevisEntity.Statut.ENVOYE);
        when(devisRepository.findByIdAndTenant_Id("d1", 1L)).thenReturn(Optional.of(devis));

        service.signerDevis("d1", PNG);

        assertThat(devis.getSignatureClientId()).isEqualTo("sig-nouvelle");
        assertThat(devis.getStatut()).isEqualTo(DevisEntity.Statut.ACCEPTE);
    }

    @Test
    @DisplayName("Un devis converti reste converti après signature")
    void signerDevisConverti() {
        boutiqueCourante();
        DevisEntity devis = new DevisEntity();
        devis.setStatut(DevisEntity.Statut.CONVERTI);
        when(devisRepository.findByIdAndTenant_Id("d1", 1L)).thenReturn(Optional.of(devis));

        service.signerDevis("d1", PNG);

        assertThat(devis.getStatut()).isEqualTo(DevisEntity.Statut.CONVERTI);
    }

    @Test
    @DisplayName("Un devis refusé ne peut pas être signé")
    void signerDevisRefuse() {
        boutiqueCourante();
        DevisEntity devis = new DevisEntity();
        devis.setStatut(DevisEntity.Statut.REFUSE);
        when(devisRepository.findByIdAndTenant_Id("d1", 1L)).thenReturn(Optional.of(devis));

        assertThatThrownBy(() -> service.signerDevis("d1", PNG)).isInstanceOf(IllegalStateException.class);
        verify(signatureRepository, never()).save(any());
    }

    @Test
    @DisplayName("Le devis d'une autre boutique est introuvable")
    void signerDevisAutreBoutique() {
        boutiqueCourante();
        when(devisRepository.findByIdAndTenant_Id("d1", 1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.signerDevis("d1", PNG)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.signatureDevis("d1")).isInstanceOf(IllegalArgumentException.class);
    }
}
