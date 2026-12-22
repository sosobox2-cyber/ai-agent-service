package com.cware.ai.inference;

import com.cware.ai.dto.InferenceRequest;
import com.cware.ai.dto.OptionMapping;
import java.util.*;
import java.util.regex.Pattern;

/**
 * 원문 수량 표기가 판매 수량으로 해석이 갈리는 상품을 찾는다. 값은 고치지 않고 자동 적용 보류 판단에만 쓴다.
 * 2026-12-08 저장 응답 분석(docs/report/2026-12-09/수량해석-보류규칙_단계.md)에서 수량 오답 승인으로 확인된 두 유형이다.
 */
public final class AmbiguousQuantityPolicy {
    private AmbiguousQuantityPolicy() {}

    /** 곱셈 구성 두 개를 +로 연결한 표기. 예: "70g x5개 + 불닭 70g x5개"는 합산(10개)이 판매 수량이다. */
    static final Pattern COMBINED = Pattern.compile("[xX×*]\\s*\\d+\\s*[가-힣a-zA-Z]{0,3}\\s*\\+[^+]{0,60}?[xX×*]\\s*\\d+");
    /** 한 포장 단위 판매 표기. 예: "머그 4P세트", "30봉(1박스)", "피크(50개) 한봉지"는 1세트·1박스·1개가 판매 수량이다. */
    static final Pattern ONE_PACKAGE = Pattern.compile("(?i)\\(\\s*1\\s*(?:박스|세트|봉지?|팩|box|set)\\s*\\)"
            + "|\\d+\\s*p\\s*세트|한\\s*(?:봉지|박스|세트|팩)"
            + "|\\d+\\s*(?:개|봉|입)\\s*\\)?\\s*(?:한|1)\\s*(?:봉지|박스|세트|팩)");
    private static final Pattern ONE = Pattern.compile("^1\\D.*");
    /** 속 개수 뒤 괄호에 포장 수를 적은 표기. 예: "90롤(3팩)", "30봉(1박스)". 1=속 개수, 2=포장 수. */
    static final Pattern INNER_WITH_PACKAGES = Pattern.compile("(?i)(?<![0-9.,])([0-9]{1,5})\\s*(?:롤|매|장|개|입|포|봉|정|캡슐|병|스틱|환|티백|구|미|p|ea)입?"
            + "\\s*\\(\\s*(?:총\\s*)?([0-9]{1,3})\\s*(?:팩|박스|세트|봉지|묶음|box|set)\\s*\\)");
    private static final Pattern VALUE = Pattern.compile("([0-9][0-9,]*(?:\\.[0-9]+)?)\\s*(\\S.*)");

    /** AI·서버 정책이 매핑한 수량이 있고, 원문이 합산 또는 한 포장 판매로 해석될 수 있으면 true. */
    public static boolean ambiguous(InferenceRequest request, List<OptionMapping> mappings) {
        List<String> values = mappings.stream().filter(m -> "수량".equals(m.targetPurchaseOptionName()))
                .map(m -> Objects.toString(m.value(), "").strip()).toList();
        if (values.isEmpty()) return false;
        String text = text(request);
        if (COMBINED.matcher(text).find()) return true;
        return values.stream().anyMatch(v -> !ONE.matcher(v).matches()) && ONE_PACKAGE.matcher(text).find();
    }

    /**
     * 수량은 맞지만 개당 값에 포장 전체와 낱개가 뒤바뀐 것으로 보이는 구매옵션을 찾는다(docs/report/2026-12-22/개당값-보류규칙_구현.md).
     * "90롤(3팩)"의 90을 팩당 개수로 낸 경우와, "30봉(1박스)"를 박스 단위로 팔면서 한 봉의 무게를 낸 경우다. 단품이 하나인 상품만 본다.
     */
    public static List<String> ambiguousPerUnit(InferenceRequest request, List<OptionMapping> mappings) {
        if (request.options().size() != 1) return List.of();
        Map<String, String> values = new HashMap<>();
        for (OptionMapping m : mappings) values.put(m.targetPurchaseOptionName(), Objects.toString(m.value(), "").strip());
        var quantity = VALUE.matcher(values.getOrDefault("수량", ""));
        if (!quantity.matches()) return List.of();
        String text = text(request), sold = number(quantity.group(1));
        boolean packageUnit = quantity.group(2).matches("(?i)박스|세트|box|set");
        Set<String> result = new LinkedHashSet<>();
        var found = INNER_WITH_PACKAGES.matcher(text);
        while (found.find()) {
            int inner = Integer.parseInt(found.group(1)), packages = Integer.parseInt(found.group(2));
            var perPack = VALUE.matcher(values.getOrDefault("개당 수량", ""));
            if (packages >= 2 && inner > packages && perPack.matches() && number(perPack.group(1)).equals(String.valueOf(inner))
                    && sold.equals(String.valueOf(packages))) result.add("개당 수량");
            if (inner >= 2 && packageUnit) for (String target : List.of("개당 중량", "개당 용량"))
                if (writtenInSource(values.get(target), text)) result.add(target);
        }
        return List.copyOf(result);
    }

    /** 계산한 값이 아니라 원문에 적힌 물리량을 그대로 쓴 경우만 true. */
    private static boolean writtenInSource(String value, String text) {
        var parsed = VALUE.matcher(Objects.toString(value, ""));
        return parsed.matches() && Pattern.compile("(?i)(?<![0-9.])" + Pattern.quote(number(parsed.group(1))) + "\\s*"
                + Pattern.quote(parsed.group(2).strip()) + "(?![a-z])").matcher(text.replaceAll("(?<=[0-9]),(?=[0-9]{3})", "")).find();
    }

    private static String number(String value) { return value.replace(",", ""); }

    private static String text(InferenceRequest request) {
        List<String> parts = new ArrayList<>(List.of(Objects.toString(request.goodsName(), ""),
                Objects.toString(request.productNoticeText(), ""), Objects.toString(request.productCompositionText(), "")));
        request.options().forEach(o -> parts.add(Objects.toString(o.optionName1(), "")));
        return String.join(" ", parts);
    }
}
