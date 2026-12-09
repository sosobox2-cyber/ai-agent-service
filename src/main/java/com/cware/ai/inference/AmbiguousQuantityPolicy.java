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

    /** AI·서버 정책이 매핑한 수량이 있고, 원문이 합산 또는 한 포장 판매로 해석될 수 있으면 true. */
    public static boolean ambiguous(InferenceRequest request, List<OptionMapping> mappings) {
        List<String> values = mappings.stream().filter(m -> "수량".equals(m.targetPurchaseOptionName()))
                .map(m -> Objects.toString(m.value(), "").strip()).toList();
        if (values.isEmpty()) return false;
        List<String> parts = new ArrayList<>(List.of(Objects.toString(request.goodsName(), ""),
                Objects.toString(request.productNoticeText(), ""), Objects.toString(request.productCompositionText(), "")));
        request.options().forEach(o -> parts.add(Objects.toString(o.optionName1(), "")));
        String text = String.join(" ", parts);
        if (COMBINED.matcher(text).find()) return true;
        return values.stream().anyMatch(v -> !ONE.matcher(v).matches()) && ONE_PACKAGE.matcher(text).find();
    }
}
