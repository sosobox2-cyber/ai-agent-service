# ai-agent-service 에이전트 가이드

상품 원본 옵션·상품 정보를 쿠팡 구매옵션으로 변환하는 Java 17 / Spring Boot 단일 Maven 모듈. 상품·DB를 직접 갱신하지 않는다. 버전·의존성 기준은 `pom.xml`이며 Java 8 파트너 저장소 설정을 복사하지 않는다. 구조는 [소스 읽기 지도](docs/source-reading-guide.md), API는 [api-reference.md](src/main/resources/static/api-reference.md), AI 동작은 [ai-operations.md](src/main/resources/static/ai-operations.md)에서 필요한 절만 읽는다. 문서와 코드가 다르면 코드·테스트가 기준이다.

```text
PurchaseOptionController → PurchaseOptionInferenceService
  → testMode: MockOptionInferenceService
  → 실제 AI: PurchaseOptionAiService(LIGHT→FULL 1회) → ResultValidator → 승인 / 검토 필요
```

## 유지할 동작
- 승인: `certain=true`, 전체·개별 최저 confidence ≥ 0.80, 구조·단위·단품·수량 근거(`QuantityEvidenceValidator`)·값 계약(`AiValueContract`, `ExplicitSizeValidator`) 통과.
- 승인돼도 `app.inference.review-only-targets`(사이즈, 모델명/품번, 개당 캡슐/정, 침구류사이즈) 대상이 허용되면 `autoApplyCandidate=false`, `ACCEPTED_REVIEW_POLICY`. 허용 옵션 생략은 승인하되, `app.inference.omission-review-targets`(수량, 패션의류/잡화 사이즈, 여성위생용품 사이즈)가 허용됐는데 최종 매핑에 빠진 단품이 있으면 같은 `ACCEPTED_REVIEW_POLICY`다(서버 단일상품 1개 정책으로 채운 수량은 생략이 아님). 수량 값이 있어도 원문이 두 곱셈 구성의 `+` 합산이거나 한 포장 판매 표기인데 수량≠1이면 같은 판정(`AmbiguousQuantityPolicy`). 단품이 하나이고 `90롤(3팩)`의 90을 개당 수량으로 냈거나 `30봉(1박스)`를 박스로 팔면서 낱개 중량·용량을 냈을 때도 같다. 두 목록과 수량 패턴 모두 확정값 평가 근거 없이 바꾸지 않는다.
- 모의 결과는 항상 `TEST_MODE`, `success=false`. 모의 성공을 실제 AI 정확도로 보고하지 않는다.
- 반려 제안은 `aiAssessment`에 보존한다. 서버가 바꾼 매핑은 `serverNormalization`을 남긴다.
- LIGHT→FULL 재추론은 한 번만. 통신 오류·낮은 confidence만으로 재호출하지 않는다.
- 서버 계산은 명시적 포장식의 포장당 용량(`PackCapacityNormalizer`)으로 한정한다. 특정 상품 하나만 맞추는 정규식은 추가하지 않는다.
- `goodsId`, `categoryName`은 AI 입력에서 제외한다. 미설정 단위에 기본 단위를 붙이지 않는다.
- 프롬프트를 바꾸면 LIGHT/FULL·Schema·파싱·버전·회귀 테스트를 함께 본다.

## 비용·보안·배포
- 실제 OpenAI 호출과 평가 실행은 사용자가 비용을 승인한 범위에서만 한다. 평가 예산 원장(`scripts/eval-diverse.cjs`)을 우회하지 않는다.
- OpenAI 키와 서비스 API 키(`AI_AGENT_API_KEY`)는 별개다. 검증 편의를 위해 운영의 인증·요청 제한을 끄지 않는다.
- `.env`·비밀값을 출력·커밋하지 않는다. 로그·평가 데이터의 실제 요청·응답 본문은 보고서에 옮기지 않는다.
- commit·push·배포는 명시적 지시가 있을 때만 한다. main push는 Railway 운영 배포다. 평가 데이터는 Railway 볼륨(`/app/data/evaluation`)에 남아 배포 후 복원이 필요 없지만, 배포 전 백업 ZIP은 받는다. 배포 후 데이터셋 목록이 비어 있으면 볼륨 연결을 확인하고 백업으로 복원한다.
- 사용자 미커밋 변경을 지우는 `reset --hard`, `clean`, 강제 checkout을 하지 않는다.

## 빌드·검증
- JDK 17 + Maven(mvnw 없음). 기본 PATH의 Java 버전을 먼저 확인한다.
- `mvn test`, `node --test src/test/js/*.test.cjs`. 승인·보안·프롬프트 경로 변경이면 전체 회귀를 돌린다.
- 통과한 검사는 변경·실패·미해결 위험이 추가되지 않으면 반복하지 않는다.
- 실행한 명령·결과와 실행하지 못한 검증을 구분해 보고한다. 환경 실패를 코드 실패로 보고하지 않는다.
- Maven·Node·Python이 있다고 가정하거나 자동 설치하지 않는다. 도구는 한 번 확인하고 세션에서 재사용한다. Git이 PATH에 없는 PC는 `C:\Program Files\Git\cmd\git.exe`를 쓰고, 소유권 경고는 전역 설정 대신 해당 저장소에 한정한 `-c safe.directory=<저장소 경로>`로 처리한다.

## 작업 방식
- 코드·프롬프트·설정 변경은 [변경 스킬](.agents/skills/ai-agent-change-workflow/SKILL.md)을 따른다. 설명·조회에는 적용하지 않는다. 스킬 본문은 `.agents` 한 곳에서 유지하고 `.claude`의 같은 이름 파일은 진입점이다.
- 위험도는 승인 결과·외부 전송·비용·API 호환성으로 판단한다. 고위험이면 구현 전에 실패 시 결과와 회귀 범위를 정한다.
- 서브에이전트는 독립 검토가 실제로 유익할 때만 쓰고, 결론은 메인 에이전트가 코드·테스트로 확인한다.
- 커밋 메시지와 보고서는 한국어. 보고서는 [보고서 규칙](docs/report/report-guide.md).
