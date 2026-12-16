package br.com.casadasmolduras.repository;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import br.com.casadasmolduras.model.ProductFilter;
import br.com.casadasmolduras.model.ProductSort;
import br.com.casadasmolduras.model.ProductVariant;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class ProductRepositoryIntegrationTest {

    @Test
    void filtersAndAggregatesMatchingVariantsInPostgresql() throws Exception {
        assumeTrue(
                Stream.of("DB_URL", "DB_USER", "DB_PASSWORD")
                        .allMatch(name -> System.getenv(name) != null
                                && !System.getenv(name).isBlank()),
                "Integração exige DB_URL, DB_USER e DB_PASSWORD.");

        ProductRepository repository = new ProductRepository();
        var initial = repository.findActivePage(new ProductFilter(1, null, null, ProductSort.ID, null, null));
        assumeTrue(!initial.items().isEmpty(), "Integração exige catálogo ativo.");
        var selected = initial.items().getFirst();
        var detail = repository.findActiveById(selected.id()).orElseThrow();
        var selectedVariant = detail.variants().getFirst();
        var matches = detail.variants().stream()
                .filter(v -> matches(v, selectedVariant))
                .toList();
        BigDecimal expectedPrice = matches.stream()
                .map(ProductVariant::price)
                .min(Comparator.naturalOrder())
                .orElseThrow();

        ProductFilter filter = new ProductFilter(
                1,
                selected.category().slug(),
                selected.name(),
                ProductSort.ID,
                expectedPrice,
                expectedPrice,
                selectedVariant.widthCm(),
                selectedVariant.heightCm(),
                selectedVariant.finish());
        var result = repository.findActivePage(filter);
        var product = result.items().stream()
                .filter(p -> p.id() == selected.id())
                .findFirst()
                .orElseThrow();
        assertEquals(0, expectedPrice.compareTo(product.startingPrice()));
        assertEquals(matches.stream().anyMatch(v -> v.availableQuantity() > 0), product.available());
        assertEquals(
                result.items().size(),
                result.items().stream().map(p -> p.id()).distinct().count());

        for (var item : result.items()) {
            var matchingVariants = repository.findActiveById(item.id()).orElseThrow().variants().stream()
                    .filter(v -> matches(v, selectedVariant))
                    .toList();
            assertFalse(matchingVariants.isEmpty(), "Medidas e acabamento devem corresponder à mesma variação.");
            var minimum = matchingVariants.stream()
                    .map(ProductVariant::price)
                    .min(Comparator.naturalOrder())
                    .orElseThrow();
            assertEquals(0, expectedPrice.compareTo(minimum));
        }

        for (ProductSort sort : new ProductSort[] {ProductSort.PRICE_ASC, ProductSort.PRICE_DESC}) {
            var sorted = repository
                    .findActivePage(new ProductFilter(1, null, null, sort, null, null))
                    .items();
            for (int i = 1; i < sorted.size(); i++) {
                var previous = sorted.get(i - 1);
                var current = sorted.get(i);
                int comparison = previous.startingPrice().compareTo(current.startingPrice());
                assertTrue(sort == ProductSort.PRICE_ASC ? comparison <= 0 : comparison >= 0);
                if (comparison == 0) assertTrue(previous.id() < current.id());
            }
        }
    }

    private static boolean matches(ProductVariant variant, ProductVariant reference) {
        return variant.widthCm().compareTo(reference.widthCm()) == 0
                && variant.heightCm().compareTo(reference.heightCm()) == 0
                && variant.finish().equalsIgnoreCase(reference.finish());
    }
}
