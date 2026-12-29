package uz.azam.shopfront.service;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.azam.shopfront.domain.Product;
import uz.azam.shopfront.domain.ProductImage;
import uz.azam.shopfront.domain.ProductVariant;
import uz.azam.shopfront.repo.CategoryRepository;
import uz.azam.shopfront.repo.ProductRepository;

import java.math.BigDecimal;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ProductService {

    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;
    private final ShopContext shopContext;

    @Transactional
    public Product create(CaptionParser.ParsedProduct parsed,
                          List<MediaGroupBuffer.PhotoRef> photos) {

        Long shopId = shopContext.shopId();

        Product product = new Product();
        product.setShopId(shopId);
        product.setName(parsed.name());
        product.setDescription(parsed.description());
        product.setNegotiable(parsed.negotiable());

        if (parsed.categorySlug() != null) {
            categoryRepository.findByShopIdAndSlug(shopId, parsed.categorySlug())
                    .ifPresent(c -> product.setCategoryId(c.getId()));
        }

        ProductVariant variant = new ProductVariant();
        variant.setPrice(parsed.price());
        variant.setInStock(true);
        product.addVariant(variant);

        int order = 0;
        for (MediaGroupBuffer.PhotoRef photo : photos) {
            ProductImage image = new ProductImage();
            image.setFileId(photo.fileId());
            image.setFileUniqueId(photo.fileUniqueId());
            image.setSortOrder(order++);
            product.addImage(image);
        }

        return productRepository.save(product);
    }

    @Transactional
    public boolean toggleStock(Long productId) {
        Product p = productRepository.findByIdAndShopId(productId, shopContext.shopId())
                .orElseThrow(() -> new IllegalArgumentException("Mahsulot topilmadi"));
        if (p.getVariants().isEmpty()) throw new IllegalArgumentException("Variant yo'q");

        boolean next = !p.getVariants().get(0).getInStock();
        p.getVariants().forEach(v -> v.setInStock(next));
        return next;
    }

    @Transactional
    public void setActive(Long productId, boolean active) {
        productRepository.findByIdAndShopId(productId, shopContext.shopId())
                .orElseThrow(() -> new IllegalArgumentException("Mahsulot topilmadi"))
                .setActive(active);
    }

    @Transactional
    public void updatePrice(Long productId, BigDecimal price) {
        Product p = productRepository.findByIdAndShopId(productId, shopContext.shopId())
                .orElseThrow(() -> new IllegalArgumentException("Mahsulot topilmadi"));
        p.setNegotiable(false);
        p.getVariants().forEach(v -> v.setPrice(price));
    }

    public record ProductSummary(
            Long id,
            String name,
            BigDecimal price,
            boolean inStock,
            boolean active
    ) {
    }

    @Transactional(readOnly = true)
    public List<ProductSummary> recentProducts(int limit) {
        return productRepository.findByShopIdOrderByCreatedAtDesc(shopContext.shopId(), PageRequest.of(0, limit))
                .stream()
                .map(this::toSummary)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ProductService.ProductSummary> search(String query, int limit) {
        return productRepository
                .findByShopIdAndNameContainingIgnoreCaseOrderByCreatedAtDesc(
                        shopContext.shopId(), query, PageRequest.of(0, limit))
                .stream()
                .map(this::toSummary)
                .toList();
    }

    private ProductSummary toSummary(Product p) {
        var v = p.getVariants().isEmpty() ? null : p.getVariants().get(0);
        return new ProductSummary(p.getId(), p.getName(),
                v != null ? v.getPrice() : null,
                v == null || v.getInStock(),
                p.getActive());
    }
}
