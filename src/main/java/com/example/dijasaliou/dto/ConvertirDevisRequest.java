package com.example.dijasaliou.dto;

import lombok.Data;

import java.time.LocalDate;

/**
 * Paramètres de conversion d'un devis en ventes.
 */
@Data
public class ConvertirDevisRequest {

    /** ESPECES (défaut), WAVE, ORANGE_MONEY, VIREMENT, CREDIT. */
    private String modePaiement;

    /** Obligatoire pour CREDIT si le devis n'est pas déjà lié à un client enregistré. */
    private String clientId;

    /** Échéance du crédit (mode CREDIT uniquement). */
    private LocalDate dateEcheance;
}
