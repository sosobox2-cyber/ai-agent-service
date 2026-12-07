package com.cware.ai.inference;

import java.util.List;
import java.util.Objects;

/**
 * AI가 값을 찾지 못한 구매옵션을 빼지 않고 value를 비워 보낸 매핑을 생략으로 취급한다.
 * 단품 ID와 구매옵션명이 있고 value만 null·공백인 항목만 제거한다. 값이 있는 매핑은 confidence가 낮아도 그대로 둔다.
 * 매핑 생략은 이미 허용된 판단이며, 제거 후 단품 누락·수량 근거 등은 기존 검증이 그대로 확인한다.
 */
public final class BlankValueOmission {
    private BlankValueOmission() {}

    public static MappingProposal normalize(MappingProposal proposal) {
        if (proposal == null || proposal.mappings() == null || proposal.mappings().stream().noneMatch(BlankValueOmission::blank))
            return proposal;
        List<MappingProposal.Entry> kept = proposal.mappings().stream().filter(e -> !blank(e)).toList();
        return new MappingProposal(proposal.certain(), proposal.confidence(), kept, proposal.reason(), proposal.quantityEvidence());
    }

    /** 키는 있으나 값만 빈 항목. 키가 없는 항목은 형식 오류로 남겨 기존 검증이 잡는다. */
    static boolean blank(MappingProposal.Entry entry) {
        return entry != null && entry.optionId() != null && !entry.optionId().isBlank()
                && entry.targetPurchaseOptionName() != null && !entry.targetPurchaseOptionName().isBlank()
                && Objects.toString(entry.value(), "").isBlank();
    }
}
