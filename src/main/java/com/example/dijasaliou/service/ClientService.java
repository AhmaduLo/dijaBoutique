package com.example.dijasaliou.service;

import com.example.dijasaliou.dto.ClientDto;
import com.example.dijasaliou.dto.PagedResponse;
import com.example.dijasaliou.entity.ClientEntity;
import com.example.dijasaliou.entity.CreditClientEntity;
import com.example.dijasaliou.entity.TenantEntity;
import com.example.dijasaliou.repository.ClientRepository;
import com.example.dijasaliou.repository.CreditClientRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@Slf4j
@RequiredArgsConstructor
public class ClientService {

    private final ClientRepository clientRepository;
    private final CreditClientRepository creditClientRepository;
    private final TenantService tenantService;

    @Transactional(readOnly = true)
    public List<ClientDto> rechercherClients(String search) {
        String searchParam = (search != null && !search.isBlank()) ? search : null;
        String tenantUuid = tenantService.getCurrentTenant().getTenantUuid();
        List<ClientEntity> clients = clientRepository.findAllWithSearch(searchParam, tenantUuid);
        Map<String, Long> countParClient = countCreditsActifsBatch(clients, tenantUuid);
        return clients.stream()
                .map(c -> ClientDto.fromEntity(c, countParClient.getOrDefault(c.getId(), 0L)))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public PagedResponse<ClientDto> obtenirClientsPagines(int page, int size, String search) {
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.ASC, "nom"));
        String searchParam = (search != null && !search.isBlank()) ? search : null;
        String tenantUuid = tenantService.getCurrentTenant().getTenantUuid();
        Page<ClientEntity> pageResult = clientRepository.findAllWithSearchPaged(searchParam, tenantUuid, pageable);
        List<ClientEntity> clients = pageResult.getContent();
        Map<String, Long> countParClient = countCreditsActifsBatch(clients, tenantUuid);
        Page<ClientDto> dtoPage = pageResult.map(c -> ClientDto.fromEntity(c, countParClient.getOrDefault(c.getId(), 0L)));
        return PagedResponse.from(dtoPage);
    }

    /**
     * Crée un client, ou renvoie sa fiche s'il existe déjà dans la boutique : un nom tapé
     * à la main lors d'une vente ne doit pas créer une nouvelle fiche à chaque fois.
     */
    @Transactional
    public ClientDto creerClient(String nom, String telephone) {
        if (nom == null || nom.isBlank()) {
            throw new IllegalArgumentException("Le nom du client est obligatoire");
        }
        TenantEntity tenant = tenantService.getCurrentTenant();
        ClientEntity existant = trouverFicheExistante(nom.trim(), telephone, tenant.getTenantUuid());
        if (existant != null) {
            return ClientDto.fromEntity(existant, countCreditsActifs(existant.getId(), tenant.getTenantUuid()));
        }
        ClientEntity client = ClientEntity.builder()
                .nom(nom.trim())
                .telephone(telephone != null ? telephone.trim() : null)
                .tenant(tenant)
                .build();
        ClientEntity saved = clientRepository.save(client);
        log.info("Client créé : {} (tenant: {})", saved.getNom(), tenant.getTenantUuid());
        return ClientDto.fromEntity(saved, 0L);
    }

    /**
     * Même nom et même téléphone : c'est le même client. Sans téléphone saisi, le nom ne
     * suffit que si toutes les fiches à ce nom ont le même numéro (sinon : homonymes).
     */
    private ClientEntity trouverFicheExistante(String nom, String telephone, String tenantUuid) {
        List<ClientEntity> memeNom = clientRepository.findByNomExact(nom, tenantUuid);
        String numero = normaliserTelephone(telephone);
        if (numero.isEmpty()) {
            long numerosDifferents = memeNom.stream()
                    .map(c -> normaliserTelephone(c.getTelephone())).distinct().count();
            return numerosDifferents == 1 ? memeNom.get(0) : null;
        }
        return memeNom.stream()
                .filter(c -> numero.equals(normaliserTelephone(c.getTelephone())))
                .findFirst().orElse(null);
    }

    /** 9 derniers chiffres : "+221 77 112 23 34" et "771122334" sont le même numéro. */
    private static String normaliserTelephone(String telephone) {
        String chiffres = telephone == null ? "" : telephone.replaceAll("\\D", "");
        return chiffres.substring(Math.max(0, chiffres.length() - 9));
    }

    @Transactional(readOnly = true)
    public ClientDto obtenirClientParId(String id) {
        ClientEntity client = clientRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Client introuvable : " + id));
        String tenantUuid = tenantService.getCurrentTenant().getTenantUuid();
        // findById n'applique pas le filtre tenant : on vérifie la boutique explicitement
        if (client.getTenant() == null || !tenantUuid.equals(client.getTenant().getTenantUuid())) {
            throw new RuntimeException("Client introuvable : " + id);
        }
        return ClientDto.fromEntity(client, countCreditsActifs(id, tenantUuid));
    }

    private long countCreditsActifs(String clientId, String tenantUuid) {
        return creditClientRepository.countCreditsActifsByClientId(clientId, CreditClientEntity.StatutCredit.SOLDE, tenantUuid);
    }

    /**
     * Compte les crédits actifs pour tous les clients en une seule requête SQL.
     * Évite le problème N+1 (1 requête au lieu de 1 par client).
     */
    private Map<String, Long> countCreditsActifsBatch(List<ClientEntity> clients, String tenantUuid) {
        if (clients.isEmpty()) return Map.of();
        List<String> ids = clients.stream().map(ClientEntity::getId).collect(Collectors.toList());
        return creditClientRepository
                .countCreditsActifsByClientIds(ids, CreditClientEntity.StatutCredit.SOLDE, tenantUuid)
                .stream()
                .collect(Collectors.toMap(
                        row -> (String) row[0],
                        row -> (Long) row[1]
                ));
    }
}
