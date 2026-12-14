package com.marianciuc.nexifly.inventory.moderation;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Brand synonym ("Chem-Pol" → "ChemPol"), vault 33 §4.2 {@code brand_aliases}. */
@Entity
@Table(name = "brand_aliases")
@Getter
@Setter
public class BrandAlias {

    @Id
    private String alias;
    private String brand;
}
