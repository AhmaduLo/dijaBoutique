package com.example.dijasaliou.controller;

import com.example.dijasaliou.service.SignatureService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Signatures dessinées dans l'application (boutique et client), imprimées sur les factures et devis.
 *
 * - GET  /api/tenant/signature                 signature de la boutique (tous les utilisateurs : elle s'imprime)
 * - PUT  /api/tenant/signature                 l'enregistrer ou la retirer (GERANT, ADMIN)
 * - POST /api/ventes/signature-client          le client signe une vente     { venteIds, signature }
 * - POST /api/ventes/signature-client/lire     signature du client d'une vente { venteIds }
 * - PUT  /api/devis/{id}/signature             le client signe un devis (bon pour accord) { signature }
 * - GET  /api/devis/{id}/signature             signature du client d'un devis
 */
@RestController
public class SignatureController {

    public record SignatureRequest(String signature) {}
    public record SignatureVentesRequest(List<String> venteIds, String signature) {}

    private final SignatureService signatureService;

    public SignatureController(SignatureService signatureService) {
        this.signatureService = signatureService;
    }

    @GetMapping("/tenant/signature")
    public ResponseEntity<Map<String, String>> signatureBoutique() {
        return ResponseEntity.ok(reponse(signatureService.signatureBoutique()));
    }

    @PutMapping("/tenant/signature")
    @PreAuthorize("hasAnyAuthority('GERANT', 'ADMIN')")
    public ResponseEntity<Map<String, String>> definirSignatureBoutique(@RequestBody(required = false) SignatureRequest body) {
        signatureService.definirSignatureBoutique(body == null ? null : body.signature());
        return ResponseEntity.ok(reponse(signatureService.signatureBoutique()));
    }

    @PostMapping("/ventes/signature-client")
    @PreAuthorize("hasAnyAuthority('USER', 'GERANT', 'ADMIN')")
    public ResponseEntity<Map<String, String>> signerVentes(@RequestBody(required = false) SignatureVentesRequest body) {
        if (body == null) throw new IllegalArgumentException("Liste de ventes invalide");
        signatureService.signerVentes(body.venteIds(), body.signature());
        return ResponseEntity.ok(Map.of("message", "Vente signée"));
    }

    @PostMapping("/ventes/signature-client/lire")
    @PreAuthorize("hasAnyAuthority('USER', 'GERANT', 'ADMIN')")
    public ResponseEntity<Map<String, String>> signatureDeVentes(@RequestBody(required = false) SignatureVentesRequest body) {
        return ResponseEntity.ok(reponse(signatureService.signatureDeVentes(body == null ? null : body.venteIds())));
    }

    @PutMapping("/devis/{id}/signature")
    @PreAuthorize("hasAnyAuthority('USER', 'GERANT', 'ADMIN')")
    public ResponseEntity<Map<String, String>> signerDevis(@PathVariable String id, @RequestBody(required = false) SignatureRequest body) {
        signatureService.signerDevis(id, body == null ? null : body.signature());
        return ResponseEntity.ok(Map.of("message", "Devis signé"));
    }

    @GetMapping("/devis/{id}/signature")
    @PreAuthorize("hasAnyAuthority('USER', 'GERANT', 'ADMIN')")
    public ResponseEntity<Map<String, String>> signatureDevis(@PathVariable String id) {
        return ResponseEntity.ok(reponse(signatureService.signatureDevis(id)));
    }

    /** { "signature": "data:image/png;base64,…" } ou { "signature": null }. */
    private static Map<String, String> reponse(String signature) {
        return Collections.singletonMap("signature", signature);
    }
}
