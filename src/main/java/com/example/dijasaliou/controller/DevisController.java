package com.example.dijasaliou.controller;

import com.example.dijasaliou.dto.ConvertirDevisRequest;
import com.example.dijasaliou.dto.DevisDto;
import com.example.dijasaliou.dto.DevisRequest;
import com.example.dijasaliou.dto.PagedResponse;
import com.example.dijasaliou.entity.DevisEntity;
import com.example.dijasaliou.entity.UserEntity;
import com.example.dijasaliou.service.DevisService;
import com.example.dijasaliou.service.UserService;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

/**
 * Devis
 *
 * GET    /devis                  → liste paginée (filtres statut, recherche, dates)
 * GET    /devis/{id}             → détail
 * POST   /devis                  → créer (BROUILLON)
 * PUT    /devis/{id}             → modifier (BROUILLON / ENVOYE uniquement)
 * PUT    /devis/{id}/envoyer     → marquer envoyé
 * PUT    /devis/{id}/accepter    → marquer accepté
 * PUT    /devis/{id}/refuser     → marquer refusé
 * POST   /devis/{id}/convertir   → créer les ventes (déduit le stock)
 * POST   /devis/{id}/dupliquer   → copie en nouveau brouillon
 * DELETE /devis/{id}             → supprimer (sauf converti)
 */
@RestController
@RequestMapping("/devis")
@Slf4j
public class DevisController {

    private final DevisService devisService;
    private final UserService userService;

    public DevisController(DevisService devisService, UserService userService) {
        this.devisService = devisService;
        this.userService = userService;
    }

    @GetMapping
    public ResponseEntity<PagedResponse<DevisDto>> getTous(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String search,
            @RequestParam(required = false, defaultValue = "TOUS") String statut,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateDebut,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFin) {
        if (size > 100) size = 100;
        return ResponseEntity.ok(devisService.getTousPagines(page, size, search, statut, dateDebut, dateFin));
    }

    @GetMapping("/{id}")
    public ResponseEntity<DevisDto> getParId(@PathVariable String id) {
        return ResponseEntity.ok(devisService.getParId(id));
    }

    @PostMapping
    public ResponseEntity<DevisDto> creer(@Valid @RequestBody DevisRequest request, Authentication auth) {
        log.info("[DEVIS] {} crée un devis pour '{}'", auth.getName(), request.getClientNom());
        return ResponseEntity.status(HttpStatus.CREATED).body(devisService.creer(request, utilisateur(auth)));
    }

    @PutMapping("/{id}")
    public ResponseEntity<DevisDto> modifier(@PathVariable String id, @Valid @RequestBody DevisRequest request) {
        return ResponseEntity.ok(devisService.modifier(id, request));
    }

    @PutMapping("/{id}/envoyer")
    public ResponseEntity<DevisDto> envoyer(@PathVariable String id) {
        return ResponseEntity.ok(devisService.changerStatut(id, DevisEntity.Statut.ENVOYE));
    }

    @PutMapping("/{id}/accepter")
    public ResponseEntity<DevisDto> accepter(@PathVariable String id) {
        return ResponseEntity.ok(devisService.changerStatut(id, DevisEntity.Statut.ACCEPTE));
    }

    @PutMapping("/{id}/refuser")
    public ResponseEntity<DevisDto> refuser(@PathVariable String id) {
        return ResponseEntity.ok(devisService.changerStatut(id, DevisEntity.Statut.REFUSE));
    }

    @PostMapping("/{id}/convertir")
    public ResponseEntity<DevisDto> convertir(@PathVariable String id,
                                              @RequestBody(required = false) ConvertirDevisRequest request,
                                              Authentication auth) {
        log.info("[DEVIS] {} convertit le devis {} en ventes", auth.getName(), id);
        return ResponseEntity.ok(devisService.convertirEnVentes(id, request, utilisateur(auth)));
    }

    @PostMapping("/{id}/dupliquer")
    public ResponseEntity<DevisDto> dupliquer(@PathVariable String id, Authentication auth) {
        return ResponseEntity.status(HttpStatus.CREATED).body(devisService.dupliquer(id, utilisateur(auth)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, String>> supprimer(@PathVariable String id, Authentication auth) {
        log.info("[DEVIS] {} supprime le devis {}", auth.getName(), id);
        devisService.supprimer(id);
        return ResponseEntity.ok(Map.of("message", "Devis supprimé"));
    }

    private UserEntity utilisateur(Authentication auth) {
        return userService.obtenirUtilisateurParEmail(auth.getName());
    }
}
