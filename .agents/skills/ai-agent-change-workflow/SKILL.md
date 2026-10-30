---
name: ai-agent-change-workflow
description: ai-agent-service의 API, AI 추론, 프롬프트·스키마, 모의 추출, 웹 화면과 설정 변경을 영향 분석부터 검증까지 수행한다. 단순 설명·조회에는 적용하지 않는다.
---

# AI Agent Service 변경 워크플로

프로젝트 경계와 실행·위임 정책은 [AGENTS.md](../../../AGENTS.md)를 따른다. 사용자 요청과 현재 세션의 권한을 확대하지 않는다.

## 시작 판단

1. 현재 동작, 기대 동작, 대상·제외 범위와 관측 가능한 완료 조건을 입력·응답 예시 또는 기존 테스트로 정리한다.
2. `Controller → InferenceService → 실제 AI 또는 testMode → ResultValidator`에서 실제 영향 경로를 확인한다. 클래스 이름만으로 호출 여부를 추측하지 않는다.
3. 위험도를 `AGENTS.md` 5절 기준으로 정한다. 작은 변경은 문서 또는 국소 코드 1~2개이면서 API·Schema·프롬프트 계약, 최종 승인, 보안, 외부 전송·비용, 공통 검증에 영향이 없을 때만이다. 동작이 바뀌지 않는 후속 문구·링크 수정은 좁은 검증으로 끝낸다.
4. 역할 문서는 해당 역할을 수행할 때만 읽고, 단계마다 에이전트를 만들지 않는다.

- [요구사항 정의](../../../docs/agents/requirements-definition.md): 계약과 완료 조건을 정할 때
- [영향 분석](../../../docs/agents/impact-analysis.md): 실행 경로와 회귀 범위를 정할 때
- [구현](../../../docs/agents/implementation.md): 변경할 때
- [테스트 검증](../../../docs/agents/test-verification.md): 관측 가능한 결과를 확인할 때
- [교차 리뷰](../../../docs/agents/cross-review.md): 누락과 회귀 가능성을 검토할 때

## 변경 유형별 확인

| 변경 | 함께 확인할 범위 |
|---|---|
| DTO·API | 입력 보정, Bean Validation, 오류 HTTP 상태, API 문서·예제·화면 요청 |
| 최종 판정·검증 | certain, 전체·개별 confidence, 반려 제안, 빈 결과, 단위·단품 조합 |
| 프롬프트·AI 파싱 | LIGHT/FULL 선택, 사용자 입력, Schema, null·필수 필드, 버전, FULL 재추론 상한 |
| 모의 추출 | 실제 AI와의 경로 분리, TEST_MODE와 자동 적용 불가, 관련 예제 |
| usage·이력 | 호출별·합계 usage, 미제공 값, elapsedMs, inferenceId, 정보 노출 |
| 웹 화면 | 요청 JSON, 예제 로딩, 단위 입력, 결과·AI 제안·사용량 표시, Node 회귀 |
| 인증·설정 | 운영 기본값, 키 부재 동작, 요청 제한, 테스트 격리 |
| 평가 하네스 | 입력 해시·trialId·중복 호출 방지, 비용 예약·미측정 usage, 평가 기준·검토 이력·백업 보존 |

## 완료

영향에 맞는 기존 mock·fixture 테스트를 실행한다. 실제 AI 호출은 사용자 요청 범위와 비용 상한이 확인된 때만 수행하고 TEST_MODE 결과와 구분한다. 운영 데이터셋을 수정하거나 배포할 때는 `AGENTS.md`의 별도 허용 경계를 따른다. 문서만 변경하면 링크·경로와 코드 설명의 일치를 확인한다. 실패는 코드와 환경으로 구분하고 수정 후 필요한 범위만 재검증한다.

실제 수행한 단계는 [보고서 규칙](../../../docs/report/report-guide.md)에 따라 저장한다. 검증 실패는 변경 결함·환경·기존 문제로 구분하고 같은 원인의 실패를 무작정 반복하지 않는다. 영향 범위가 커지면 요구사항과 검증 계획을 다시 판단한다. 마지막으로 `git diff`·`git status --short`에서 사용자 변경과 범위 밖 파일 보존을 확인하고, 변경 내용·검증 결과·미검증 범위·보고서 링크를 한국어로 전달한다.
