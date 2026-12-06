package com.marianciuc.nexifly.inventory.moderation;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.TenantGuard;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.inventory.catalog.MasterProduct;
import com.marianciuc.nexifly.inventory.catalog.MasterProductRepository;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.catalog.OfferRepository;
import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.plan.EntitlementsProjection;
import com.marianciuc.nexifly.inventory.product.Product;
import com.marianciuc.nexifly.inventory.product.ProductService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Wystaw na rynku": puts a company product on the marketplace by running the existing proposal flow with the
 * product's data. The offer gets the product's id; republishing after the offer was archived revives the same row.
 */
@Service
public class ProductPublishService {

    public record PublishInput(BigDecimal netPrice, Integer moq, Integer multiple, Integer leadTimeDays) {
    }

    private final ProductService productService;
    private final ProposalSubmitService submit;
    private final EntitlementsProjection entitlements;
    private final MasterProductRepository masters;
    private final OfferRepository offers;
    private final ModerationEvents events;

    public ProductPublishService(ProductService productService, ProposalSubmitService submit,
                                 EntitlementsProjection entitlements, MasterProductRepository masters,
                                 OfferRepository offers, ModerationEvents events) {
        this.productService = productService;
        this.submit = submit;
        this.entitlements = entitlements;
        this.masters = masters;
        this.offers = offers;
        this.events = events;
    }

    @Transactional
    public SellerDtos.SubmitNewProductResult publish(UUID productId, PublishInput in) {
        new TenantGuard().requireCapability("SELL");
        UUID company = Caller.companyId();
        Product product = productService.require(company, productId);
        entitlements.requireMarket(company);
        if (in == null || in.netPrice() == null) {
            throw new BadRequestException("netPrice is required");
        }
        if (in.leadTimeDays() != null && in.leadTimeDays() < 0) {
            throw new BadRequestException("leadTimeDays must not be negative");
        }
        if (Product.ARCHIVED.equals(product.getStatus())) {
            throw new BadRequestException("an archived product cannot be published");
        }
        if (product.getGtin() == null || product.getGtin().isBlank()) {
            throw new BadRequestException("gtin is required to publish");
        }
        if (product.getCategoryId() == null || product.getCategoryId().isBlank()) {
            throw new BadRequestException("categoryId is required to publish");
        }

        var offerDraft = new SellerDtos.DraftOffer(product.getSku(), product.getBatchPolicy(), in.moq(), in.multiple(),
                null);
        var price = new SellerDtos.DraftPrice("manual", Dec.money(in.netPrice()), product.getUnitCost().toPlainString(),
                null, List.of(new SellerDtos.PriceTierValue(1, Dec.money(in.netPrice()))));
        var stock = new SellerDtos.DraftStock(true, null, null, null, null, null);
        MasterProduct master = masters.findFirstByGtinAndStatusIn(product.getGtin(), MatchingEngine.LIVE).orElse(null);
        SellerDtos.SubmitNewProductResult result;
        if (master != null) {
            var ref = new SellerDtos.CatalogProduct(master.getId().toString(), master.getName(), master.getBrand(),
                    master.getGtin(), null, master.getUnit(), master.getPallet(), null, null,
                    master.getStatus().name(), master.isVerified(), Map.of());
            result = submit.submitOffer(new SellerDtos.NewProductDraft("offer", ref, null, offerDraft, price, stock,
                    1.0));
        } else {
            var draftProduct = new SellerDtos.DraftProduct(product.getName(), product.getBrand(), product.getGtin(),
                    product.getCategoryId(), productService.unitLabel(product.getBaseUnit()),
                    new SellerDtos.DraftAttributes("", "", "", "missing"), product.getGrossWeightKg().toPlainString(),
                    product.getDimensionsMm(), 0, List.of());
            result = submit.submitProposal(new SellerDtos.NewProductDraft("proposal", null, draftProduct, offerDraft,
                    price, stock, 0.0));
        }
        if (in.leadTimeDays() != null) {
            Offer offer = offers.findById(productId).orElseThrow();
            offer.setLeadTimeDays(in.leadTimeDays());
            offers.saveAndFlush(offer);
            events.offerUpserted(offer);
        }
        return result;
    }
}
