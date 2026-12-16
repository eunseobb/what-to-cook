package com.whattocook.price.service;

import com.whattocook.ingredient.domain.Ingredient;
import com.whattocook.price.client.NaverShoppingItem;
import com.whattocook.price.domain.IngredientPriceSearchMapping;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 검색 결과 상위 N개에서 쓸 수 없는 상품을 거르고 기준 단위당 가격의 중앙값을 낸다.
 * 거르는 상품: 일반 상품이 아님(중고·단종·판매예정), 카테고리 불일치, 제외 단어 포함, 묶음(×3, 1kg+1kg, 세트, 500g 2팩 등),
 * 상품명에서 기준 단위로 환산할 수 있는 용량을 찾지 못함.
 */
final class NaverPriceCalculator {

    private static final Set<String> NORMAL_PRODUCT_TYPES = Set.of("1", "2", "3");
    private static final Pattern TAG = Pattern.compile("<[^>]+>");
    private static final Pattern THOUSANDS_COMMA = Pattern.compile("(?<=\\d),(?=\\d{3})");
    private static final Pattern BUNDLE = Pattern.compile("[xX×*]\\s*\\d|\\d\\s*\\+\\s*\\d|묶음|세트|모음|골라|택\\s*\\d");
    // 용량 바로 뒤 2 이상의 개수(500g 2팩): 전체 가격을 한 포장 용량으로 나누게 되므로 묶음으로 본다
    private static final Pattern PACK_COUNT_AFTER_QUANTITY = Pattern.compile("^\\s*(\\d+)\\s*(?:개입|팩|개|봉|입)");
    private static final int SCALE = 4;

    private NaverPriceCalculator() {
    }

    static Optional<BigDecimal> medianPricePerBaseUnit(List<NaverShoppingItem> items,
                                                       IngredientPriceSearchMapping mapping, int minSamples) {
        Map<String, BigDecimal> unitFactors = unitFactors(mapping.getIngredient());
        Pattern quantity = quantityPattern(unitFactors.keySet());
        List<String> excludes = mapping.excludeKeywordList();
        List<BigDecimal> prices = items.stream()
                .filter(item -> NORMAL_PRODUCT_TYPES.contains(item.productType()))
                .filter(item -> matchesCategory(item, mapping.getCategoryKeyword()))
                .map(item -> pricePerBaseUnit(item, excludes, quantity, unitFactors))
                .flatMap(Optional::stream)
                .sorted()
                .toList();
        if (prices.size() < Math.max(minSamples, 1)) {
            return Optional.empty();
        }
        int mid = prices.size() / 2;
        BigDecimal median = prices.size() % 2 == 1 ? prices.get(mid)
                : prices.get(mid - 1).add(prices.get(mid)).divide(BigDecimal.valueOf(2), SCALE, RoundingMode.HALF_UP);
        return Optional.of(median.setScale(SCALE, RoundingMode.HALF_UP));
    }

    private static Optional<BigDecimal> pricePerBaseUnit(NaverShoppingItem item, List<String> excludes,
                                                         Pattern quantity, Map<String, BigDecimal> unitFactors) {
        String title = item.title() == null ? "" : THOUSANDS_COMMA.matcher(TAG.matcher(item.title()).replaceAll(""))
                .replaceAll("");
        if (BUNDLE.matcher(title).find() || excludes.stream().anyMatch(title::contains)) {
            return Optional.empty();
        }
        BigDecimal price = parsePositive(item.lprice());
        Matcher m = quantity.matcher(title);
        if (price == null || !m.find()) {
            return Optional.empty();
        }
        Matcher pack = PACK_COUNT_AFTER_QUANTITY.matcher(title.substring(m.end()));
        // int 범위를 넘는 숫자도 예외 없이 비교한다. 상품 하나 때문에 배치 전체가 멈추면 안 된다.
        if (pack.find() && new BigDecimal(pack.group(1)).compareTo(BigDecimal.ONE) > 0) {
            return Optional.empty();
        }
        BigDecimal amount = new BigDecimal(m.group(1)).multiply(unitFactors.get(m.group(2).toLowerCase(Locale.ROOT)));
        return amount.signum() > 0 ? Optional.of(price.divide(amount, SCALE, RoundingMode.HALF_UP)) : Optional.empty();
    }

    /** 단위 → 기준 단위 환산량. g·ml 계열 표준 환산에 재료 마스터의 포장 단위 환산(예: 양파 1개 = 200g)을 더한다. */
    private static Map<String, BigDecimal> unitFactors(Ingredient ingredient) {
        Map<String, BigDecimal> factors = new HashMap<>();
        String base = ingredient.getBaseUnit().toLowerCase(Locale.ROOT);
        factors.put(base, BigDecimal.ONE);
        if (base.equals("g")) {
            factors.put("kg", BigDecimal.valueOf(1000));
        } else if (base.equals("ml")) {
            factors.put("l", BigDecimal.valueOf(1000));
        }
        ingredient.getUnitConversions().forEach((unit, amount) -> factors.putIfAbsent(unit.toLowerCase(Locale.ROOT),
                amount));
        return factors;
    }

    /** 숫자 + 단위. 긴 단위부터 맞춰 "kg"가 "g"로, "ml"이 "l"로 잘리지 않게 한다. 영문 단위 뒤에 영문이 이어지면 단위로 보지 않는다. */
    private static Pattern quantityPattern(Set<String> units) {
        String alternation = units.stream()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .map(Pattern::quote)
                .collect(Collectors.joining("|"));
        return Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(" + alternation + ")(?![a-zA-Z])", Pattern.CASE_INSENSITIVE);
    }

    private static boolean matchesCategory(NaverShoppingItem item, String keyword) {
        return keyword == null || keyword.isBlank()
                || Stream.of(item.category1(), item.category2(), item.category3(), item.category4())
                .anyMatch(keyword::equals);
    }

    private static BigDecimal parsePositive(String value) {
        try {
            BigDecimal parsed = new BigDecimal(value);
            return parsed.signum() > 0 ? parsed : null;
        } catch (NumberFormatException | NullPointerException e) {
            return null;
        }
    }
}
