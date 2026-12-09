package com.example.dijasaliou.repository;

import com.example.dijasaliou.entity.DevisEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Optional;

@Repository
public interface DevisRepository extends JpaRepository<DevisEntity, String> {

    /** Recherche par id restreinte au tenant (findById n'applique pas le filtre Hibernate). */
    Optional<DevisEntity> findByIdAndTenant_Id(String id, Long tenantId);

    /** Devis converti à l'origine d'un panier de ventes (groupeVenteId). */
    Optional<DevisEntity> findFirstByGroupeVenteIdAndTenant_Id(String groupeVenteId, Long tenantId);

    @Query(value = "SELECT COALESCE(MAX(CAST(SUBSTRING(numero_devis, LENGTH(:prefix) + 1) AS UNSIGNED)), 0) " +
                   "FROM devis WHERE numero_devis LIKE CONCAT(:prefix, '%')", nativeQuery = true)
    int findMaxSequenceForPrefix(@Param("prefix") String prefix);

    /**
     * Recherche paginée : statut, texte (client, numéro, téléphone) et plage de dates de devis.
     */
    @Query("SELECT d FROM DevisEntity d WHERE d.tenant.id = :tenantId AND " +
           "(:statut IS NULL OR d.statut = :statut) AND " +
           "(:search IS NULL OR LOWER(d.clientNom) LIKE LOWER(CONCAT('%', :search, '%')) " +
           "OR LOWER(d.numeroDevis) LIKE LOWER(CONCAT('%', :search, '%')) " +
           "OR LOWER(d.telephoneClient) LIKE LOWER(CONCAT('%', :search, '%'))) AND " +
           "(:dateDebut IS NULL OR d.dateDevis >= :dateDebut) AND " +
           "(:dateFin IS NULL OR d.dateDevis <= :dateFin)")
    Page<DevisEntity> findAllWithSearch(@Param("tenantId") Long tenantId,
                                        @Param("statut") DevisEntity.Statut statut,
                                        @Param("search") String search,
                                        @Param("dateDebut") LocalDate dateDebut,
                                        @Param("dateFin") LocalDate dateFin,
                                        Pageable pageable);

    /** Passe en EXPIRE les devis non conclus dont la date de validité est dépassée (tous tenants). */
    @Modifying
    @Query("UPDATE DevisEntity d SET d.statut = com.example.dijasaliou.entity.DevisEntity.Statut.EXPIRE, " +
           "d.lastModifiedDate = :now " +
           "WHERE d.statut IN :statuts AND d.dateValidite < :aujourdhui")
    int expirerDevisPerimes(@Param("statuts") Collection<DevisEntity.Statut> statuts,
                            @Param("aujourdhui") LocalDate aujourdhui,
                            @Param("now") LocalDateTime now);
}
