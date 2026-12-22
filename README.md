# ai-agent-service

개발·테스트와 오류 확인은 **IntelliJ 로컬 서버(`http://127.0.0.1:8081`) 기준**으로 진행합니다. Docker 반영·배포는 별도 요청이 있을 때 진행합니다.

엑셀 기반 테스트·기준값 비교·성공 확인·회귀 추적은 **[스토아 운영상품 테스트](docs/evaluation-management.md)**를 참고하세요. 로컬 테스트 화면은 `http://127.0.0.1:8081/evaluation.html`입니다.

IntelliJ의 **AI Agent Service** 실행 구성에는 테스트 관리 활성화와 샘플 경로(`data/evaluation-samples/sample.xls`)가 설정되어 있습니다. 실행 구성을 변경한 뒤에는 서버를 Stop → Run으로 재시작해야 합니다. 샘플 파일은 Git에 포함되지 않으므로 다른 PC에서는 해당 경로에 파일을 두거나 화면에서 Excel을 직접 업로드하세요. IntelliJ와 Docker는 데이터 저장소와 환경 변수가 별개이며, 실제 AI는 각 서버의 `OPENAI_API_KEY`를 사용합니다.

서비스 API Key 인증과 인스턴스별 30회/분 제한이 기본 활성화됩니다. 운영 시작 전에 OpenAI Key와 별개인 `AI_AGENT_API_KEY`를 Secret에 설정해야 합니다. 브라우저 테스트 페이지에는 Key를 넣지 않습니다. 설정·호출 방법과 로컬 개발 방법은 [API 보호 안내](docs/api-protection.md)를 참고하세요.

AI 호출 처리시간은 `elapsedMs`(ms)로 파일 로그와 콘솔에 기록하고 API Usage에도 반환합니다. 콘솔 출력은 기본 활성화이며 `AI_USAGE_LOG_ENABLED=false`로 끌 수 있습니다.

LIGHT 입력 최적화 v27은 [변경·측정 기록](docs/light-token-optimization.md)을 참고하세요. LIGHT calculation은 null 전용 Schema를 사용하며 FULL의 기존 계산 계약은 유지합니다.

AI 호출별 상품코드(`goodsId`), 내부 카테고리(`categoryName`), 실제 토큰 Usage, 결과 메타데이터와 응답시간을 전용 JSONL에 기록합니다. `scripts/measure-ai-failover.ps1 -GroupBy goodsId` 또는 `-GroupBy categoryName`으로 모드별 사용 현황과 재추론 전환율을 집계할 수 있습니다. 저장 경로·일별 Rolling·30일 보관·외부 가격 설정은 [AI 호출 이력 안내](docs/ai-call-history.md)를 참고하세요.

상품의 원본 단품 옵션명에서 쿠팡 구매옵션 값을 추출하는 Spring Boot 서비스입니다. 원본 옵션은 `optionId`와 `optionName1`만 전달합니다. 예를 들어 `블랙/90`이라는 **한 문자열**에서 `패션의류/잡화 사이즈=90`, `색상=블랙`을 만들 수 있습니다.

내부 / SK스토아 카테고리명은 선택 필드 `categoryName`으로 서버에 전달합니다. 상품 ID(`goodsId`)와 내부 카테고리(`categoryName`)는 로그·집계·입력 식별에 사용하며 실제 AI 입력에서는 제외합니다. 상품명·정보고시·구성·허용 구매옵션·단위 설정·단품 ID와 옵션명은 AI에 전달합니다. 카테고리의 누락, null, 빈 문자열 또는 공백뿐인 값을 허용하며, 입력하는 경우 최대 500자입니다. 500자를 초과하면 HTTP 400의 `INVALID_REQUEST`로 반환합니다.

SK스토아 상품정보고시는 필수 필드 `productNoticeText`에 하나의 긴 텍스트로 전달합니다. 실제 AI는 이 내용을 원본 옵션명의 의미를 판단하는 참고 자료로 사용합니다.

본품 구매옵션은 해당 제품의 판매 수량·개당 용량을 기준으로 판단합니다. 같은 본품의 `4병 (무료체험 1병 포함)`은 무료체험을 포함한 판매 총수량 `4개`를 유지합니다. 별도 추가 체험분은 합산하지 않으며 다른 종류의 동봉 제품 수량도 본품에 합산하지 않습니다. 예를 들어 모닝젤 클렌저 150ml 4병과 티슈 4개 구성에서는 클렌저의 `개당 용량=150ml`, `수량=4개`를 기대합니다. 실제 원문이 충돌하거나 대상 본품이 불명확하면 검토 대상으로 반환합니다.

상품 기술서의 구성은 선택 필드 `productCompositionText`로 전달할 수 있습니다. 테스트 화면에서는 상품정보고시 아래의 **상품 기술서 · 구성 (선택)** 입력란이 기본으로 펼쳐져 있습니다. 클릭해 접어도 입력 내용은 유지되고 요청에 포함됩니다. 페이지를 처음 열면 예제가 자동 입력되지 않으며, 상품 정보와 옵션 입력란이 빈 상태로 시작합니다. 첫 단품 ID는 자동으로 `1`이 입력됩니다.

프로젝트 소개와 화면 사용 방법은 [비개발자용 안내](docs/project-overview.md), 기술 사양과 처리 흐름은 [기술 담당자용 문서](docs/project-flow.md)를 참고하세요.

실제 AI 추론은 입력된 모든 단품을 각각 처리합니다. LIGHT 결과가 `certain=false`이거나 서버의 매핑·응답 검증에 실패하면 동일한 상품 데이터로 FULL을 한 번만 호출합니다. 정상 LIGHT와 처음부터 FULL인 요청은 AI를 한 번만 호출하며, FULL도 검증에 실패하면 `REVIEW_REQUIRED`로 반환합니다. 낮은 confidence만으로 재호출하지 않으며 기존 최종 자동 적용 신뢰도 기준은 유지합니다. API 호출 오류는 이 재추론의 대상이 아닙니다. 두 호출의 실제 사용량과 전환 사유는 동일한 `inferenceId`로 JSONL에 기록합니다. 설정과 통계 집계는 [AI Failover 문서](docs/ai-inference-failover.md)를 참고하세요. 프롬프트 버전은 `coupang-option-v27`입니다. 기존 Prompt·User Prompt·JSON Schema·PromptSelector는 유지합니다.

구매옵션별 단위를 설정하지 않은 항목은 AI가 원문과 옵션 의미에서 판단한 값·단위를 그대로 반환합니다. 예를 들어 화면크기는 `109cm`, `43인치`로 반환하며 임의로 `개`를 붙이지 않습니다. 단위를 설정한 항목에만 선택지·기본단위 규칙과 서버 단위 검증을 적용합니다.

플럭스 TV 화면크기 예제(`50945478`)는 [요청 JSON](examples/tv-request.json)과 테스트 화면의 예제 불러오기에 포함되어 있습니다. 구매옵션별 단위 설정 없이 테스트 모드에서 `화면크기(cm)=109cm`, `화면크기(in)=43인치`, `화면크기 (cm/(인치))=109cm(43인치)`를 확인할 수 있습니다. 모의 추출은 명시된 화면크기만 처리하며 설치지원방식·스탠드/벽걸이 구분·모델명은 실제 AI 판단으로 확인합니다.

일반 색상·사이즈·핏 요청은 LIGHT 프롬프트를 사용하며 계산형·단위 설정·알 수 없는 옵션 요청은 기존 FULL 프롬프트를 사용합니다. `AI_PROMPT_MODE=FULL`로 전체 요청을 기존 방식으로 처리할 수 있습니다. 개발 프로필(`SPRING_PROFILES_ACTIVE=dev`)에서는 민감정보 없이 실제 호출별 토큰·캐시·비용 메트릭을 기록합니다. 분석, 설정 및 전후 비교 방법은 [AI 토큰 최적화 문서](docs/ai-token-optimization.md)를 참고하세요. 프롬프트를 수정하기 전에 케이스별 실제 정답률과 이미 실패한 수정 기록을 [프롬프트 평가 기준선](docs/prompt-eval-baseline.md)에서 확인하세요. 검증 통과율은 값의 정확성을 보장하지 않습니다.

테스트 페이지의 최종 단품 결과 아래에서 **AI 호출·토큰 사용량**을 펼치면 현재 요청의 LIGHT/FULL 모드, 호출별 토큰과 예상 비용, FULL 재추론을 포함한 합계를 확인할 수 있습니다. 실제 API가 제공하지 않은 수치는 `확인 불가`로 표시하며 테스트 모드는 AI 호출이 없음을 안내합니다. 콘솔 로그 설정과 관계없이 응답의 `aiUsage` 메트릭을 표시합니다.

통합 사용설명서 원본은 [user-guide.md](src/main/resources/static/user-guide.md)이며 테스트 페이지 상단의 **사용설명서** 버튼에서 열 수 있습니다. `/user-guide.html`은 MD 원본을 읽어 목차·표·코드 블록을 표시합니다.

API 명세서는 테스트 페이지 상단의 **API 명세서** 버튼에서 열 수 있습니다. `/api-reference.html`은 [api-reference.md](src/main/resources/static/api-reference.md)를 읽어 요청·응답 필드, 단위 설정, 호출 코드, 사용량과 오류 처리 규칙을 왼쪽 목차와 함께 제공합니다.

API 연동의 결과 처리 규칙은 명세서 앞부분의 **연동 시 중요**에서 확인하세요. LIGHT/FULL 선택·재추론 설정·프롬프트·검증 한계·JSONL 운영 설정은 [AI 내부 설계/운영 문서](src/main/resources/static/ai-operations.md)로 분리했습니다. API 명세서 상단의 **AI 내부 설계/운영** 링크(`/ai-operations.html`)에서 열 수 있습니다. 코드 대조 결과와 운영 TODO는 [명세 검토 기록](docs/api-reference-review.md)에 정리했습니다.

## 커밋 메시지 규칙

앞으로 커밋 메시지의 제목과 본문은 한글로 작성합니다. 변경 내용을 간결하고 구체적으로 설명하며, 코드 식별자·파일명·기술 용어는 필요한 경우 원문을 유지합니다.

예: `상품 옵션 추론의 수량 검증 개선`, `Docker 실행 방법 문서 보완`

## 서버 배포 규칙

서버 배포는 사용자가 명시적으로 지시한 경우에만 진행합니다. 코드 수정·커밋·테스트 요청만으로 배포를 진행하지 않습니다. 운영 서버 업데이트와 재배포도 이 규칙을 따릅니다.

## 실행과 웹 테스트 화면

실행 전에 [사용설명서의 API Key 및 호출 제한 설정](src/main/resources/static/user-guide.md#9-api-key-및-호출-제한-설정)을 확인하세요. 운영에서는 서비스 Key를 설정하고 인증을 켜야 합니다. 브라우저 테스트 페이지로 로컬 추론을 실행하려면 dev 프로필 또는 `AI_AGENT_SECURITY_ENABLED=false`를 사용합니다. 실제 AI 호출에는 별도로 `OPENAI_API_KEY`가 필요합니다.

Java 17이 필요합니다. 내장 Tomcat을 사용하므로 Tomcat을 별도로 설치하거나 실행할 필요는 없습니다. IntelliJ에서 `pom.xml`을 Maven 프로젝트로 열고 Project SDK를 JDK 17로 지정한 다음 **AI Agent Service** 실행 구성을 실행하세요. 이 PC의 JDK 17 경로는 `C:\Program Files\Java\jdk-17`입니다. 기본 Java 8로는 실행할 수 없습니다.

서버가 시작되면 [http://127.0.0.1:8081/](http://127.0.0.1:8081/)에서 상품 정보와 옵션을 직접 입력할 수 있습니다. **테스트 모드**는 API 키 없이 `핏`, `색상`, 숫자 `사이즈`의 기본 패턴을 모의 추출합니다. 테스트 결과에는 `inferenceSource=TEST`, `errorCode=TEST_MODE`, `success=false`, `autoApplyCandidate=false`, `confidence=0`이 표시되며 자동 적용 대상이 아닙니다. 인식하지 못하는 표현을 시험하거나 실제 AI 추론을 사용하려면 실행 환경에 `OPENAI_API_KEY`를 설정하고 화면에서 테스트 모드를 끄세요.

이미 빌드한 JAR은 다음과 같이 실행할 수 있습니다. 소스나 화면을 바꿨다면 JAR을 다시 빌드해야 변경 사항이 반영됩니다. 이전 화면이 보이면 서버를 재시작하고 브라우저에서 Ctrl+F5로 새로고침하세요.

```powershell
& 'C:\Program Files\Java\jdk-17\bin\java.exe' -jar .\target\ai-agent-service-0.1.0-SNAPSHOT.jar
```

기본 포트는 `8081`, 바인딩 주소는 `127.0.0.1`이며 각각 `PORT`, `SERVER_ADDRESS` 환경 변수로 변경할 수 있습니다. 종료하려면 IntelliJ의 Stop 버튼 또는 터미널의 Ctrl+C를 사용하세요.

## Docker 실행

Docker Engine과 Compose 플러그인이 필요합니다. Windows에서는 Docker Desktop을 실행하고 Linux 컨테이너를 사용하세요. Java와 Maven은 이미지 빌드 과정에서 제공되므로 호스트에 별도로 설치할 필요가 없습니다.

프로젝트 루트에서 실행합니다.

```powershell
docker compose up -d --build
docker compose logs -f
```

[http://127.0.0.1:8081/](http://127.0.0.1:8081/)에 접속한 뒤 테스트 모드를 사용하면 API 키 없이 확인할 수 있습니다. 첫 빌드는 이미지와 Maven 의존성을 다운로드하므로 시간이 걸릴 수 있습니다. 빌드 중 기존 테스트도 실행하며, 실패하면 이미지 생성이 중단됩니다.

실제 AI 추론을 사용하거나 호스트 포트를 변경하려면 `.env.example`을 `.env`로 복사하고 값을 수정한 다음 `docker compose up -d`를 다시 실행하세요. 기존 `.env`가 있다면 복사하지 말고 필요한 값을 추가하세요.

```powershell
Copy-Item .env.example .env
```

`.env`의 `OPENAI_API_KEY`에 키를 입력합니다. IntelliJ가 이미 8081 포트를 사용 중이면 `HOST_PORT=8082`로 설정하고 `http://127.0.0.1:8082/`에 접속하세요. 기본적으로 이 PC에서만 접속할 수 있습니다. 다른 PC에서도 접속하게 하려면 `HOST_ADDRESS=0.0.0.0`으로 설정하고 호스트 방화벽에서 해당 포트를 허용하세요.

컨테이너 내부는 `0.0.0.0:8081`로 실행됩니다. `.env`는 Git과 Docker 빌드 컨텍스트에서 제외되며 API 키는 실행 시 환경 변수로 전달됩니다. 소스 수정 후에는 `docker compose up -d --build`로 다시 빌드하세요.

```powershell
# 상태 확인
docker compose ps
# 종료 및 컨테이너 제거
docker compose down
```

Compose 없이 직접 실행할 수도 있습니다.

```powershell
docker build -t ai-agent-service:local .
docker run -d --name ai-agent-service -p 127.0.0.1:8081:8081 ai-agent-service:local
```

Dockerfile은 [Docker의 다단계 빌드 방식](https://docs.docker.com/build/building/multi-stage/)으로 Maven 빌드 환경과 Java 실행 환경을 분리하며, 실행 컨테이너는 일반 사용자로 동작합니다.

## 회사 리눅스 서버 배포

`mvn -Pserver-dist clean package`로 실행 JAR과 시작·종료 스크립트를 담은 ZIP을 만듭니다. 설치, 환경변수, 확인, 되돌리기 방법은 [회사 서버 배포 안내](docs/company-server-deploy.md)를 참고하세요.

## Vercel 배포

Vercel의 [Container Images](https://vercel.com/docs/functions/container-images) 기능으로 테스트 화면과 Spring Boot API를 함께 배포합니다. 이 기능은 현재 베타이며 Vercel Functions의 요금 및 실행 제한이 적용됩니다. 프로젝트 루트의 `Dockerfile.vercel`을 자동 감지해 Java 17 이미지로 빌드하고 모든 요청을 컨테이너로 연결합니다.

1. 프로젝트를 GitHub 저장소에 올립니다. `.env`와 실제 API 키는 커밋하지 않습니다.
2. Vercel에서 **Add New → Project**를 선택하고 해당 저장소를 Import합니다. Root Directory는 `pom.xml`과 `Dockerfile.vercel`이 있는 프로젝트 루트로 지정합니다.
3. 배포 설정의 Environment Variables에 아래 값을 추가합니다. 실제 AI를 사용할 환경(Production 및 필요하면 Preview)에 적용합니다.

| 환경 변수 | 값 |
|---|---|
| `PORT` | `8081` — Vercel이 전달할 포트와 서버 포트를 일치시킵니다. |
| `SERVER_ADDRESS` | `0.0.0.0` |
| `AI_AGENT_SECURITY_ENABLED` | `true` — 운영 서비스 API 인증을 활성화합니다. 기본값도 `true`입니다. |
| `AI_AGENT_API_KEY` | 필수. `OPENAI_API_KEY`와 별도로 발급한 충분히 긴 임의 Secret입니다. 모의 테스트만 사용해도 인증이 켜져 있으면 필요합니다. |
| `AI_AGENT_API_KEY_ID` | `internal-test` 또는 영문·숫자·점·밑줄·하이픈으로 된 1~100자 식별자. Secret과 다른 값을 사용합니다. |
| `OPENAI_API_KEY` | 실제 AI 추론에 사용할 API 키. 모의 테스트만 할 때는 생략합니다. |
| `OPENAI_MODEL` | `gpt-4.1-mini` (선택) |

4. **Deploy**를 실행합니다. 이미지 빌드 중 `mvn verify`로 테스트도 실행합니다.
5. 발급된 배포 주소의 `/`에서 화면과 문서가 열리는지 확인합니다. 인증이 켜진 운영 환경에서는 API 클라이언트나 사내 서버에서 `X-API-Key` 헤더에 서비스 키를 넣어 추론 API를 호출합니다. `testMode=true`도 동일하게 인증이 필요합니다. 브라우저 테스트 페이지는 서비스 키를 전송하지 않으므로 추론 요청이 401로 거부됩니다. 실제 AI 호출에는 별도로 `OPENAI_API_KEY`가 필요합니다. 호출 예시는 [API 보호 안내](docs/api-protection.md)를 참고하세요.

### 시작 실패: Service API key and a valid API key ID must be configured

`ApiProtectionConfig` 생성 중 이 오류가 발생하면 서비스 API 인증 설정을 확인하세요. 인증은 기본적으로 켜져 있으며, `AI_AGENT_API_KEY`가 비어 있거나 키와 ID가 같거나 `AI_AGENT_API_KEY_ID`가 위 형식에 맞지 않으면 서버 시작을 중단합니다. `OPENAI_API_KEY`만 설정해도 이 검증을 통과하지 못합니다.

Vercel 프로젝트의 **Settings → Environment Variables**에서 `AI_AGENT_API_KEY`와 유효한 `AI_AGENT_API_KEY_ID`를 설정하고, 실패한 배포의 환경(Production 또는 Preview)에 적용했는지 확인한 뒤 새로 배포하세요. 기존 배포에는 환경변수 변경이 반영되지 않습니다([Vercel 환경변수 안내](https://vercel.com/docs/environment-variables)). Docker Compose에서는 같은 값을 `.env`에 설정한 뒤 컨테이너를 다시 생성합니다. Java 직접 실행은 `.env`를 자동으로 읽지 않으므로 실행 환경변수로 전달해야 합니다.

로컬 브라우저 테스트에는 `SPRING_PROFILES_ACTIVE=dev` 또는 `AI_AGENT_SECURITY_ENABLED=false`를 사용할 수 있습니다. 공개 운영 서비스에는 인증을 켜 둡니다.

Vercel은 로컬 `.env`나 `compose.yaml`을 실행 환경 설정으로 사용하지 않습니다. 환경 변수를 변경했다면 새로 배포해야 반영됩니다. 한동안 요청이 없으면 컨테이너가 내려갔다가 다음 요청에 다시 시작하므로 첫 접속은 느릴 수 있습니다. 실제 AI 호출에 사용하는 페이지이므로 공유 범위에 맞게 Vercel Deployment Protection 또는 앱 인증으로 접근을 제한하세요.

`AI_RATE_LIMIT`(HTTP 429)은 OpenAI의 크레딧 또는 호출·사용 한도 문제일 수 있습니다. Vercel 배포로 해결되지 않으며, OpenAI 계정의 크레딧과 한도를 별도로 확인해야 합니다.

## Railway에서 인증 설정이 반영되지 않을 때

Railway의 해당 서비스 **Variables**에서 `AI_AGENT_SECURITY_ENABLED=false`를 설정했는데도 `Service API key and a valid API key ID must be configured`로 종료된다면 다음을 확인하세요. 현재 코드에서는 인증 설정의 최종값이 `false`일 때 이 예외를 발생시키지 않습니다.

1. 실패한 Spring Boot 서비스와 동일한 Railway 환경에 변수를 설정했는지 확인합니다. Shared Variable이라면 해당 서비스에 연결되어 있는지도 확인합니다.
2. 변수 변경으로 생긴 **staged changes**를 검토하고 **Deploy**로 적용합니다. 변수 저장만으로 실행 중인 배포에 적용되는 것은 아닙니다([Railway 변수 안내](https://docs.railway.com/variables)). 변경 적용 후 생성된 배포의 로그를 확인합니다.
3. 계속 실패하면 `APP_SECURITY_ENABLED`, `SPRING_APPLICATION_JSON`, Java 옵션의 `-Dapp.security.enabled`, Start Command의 `--app.security.enabled` 등 같은 설정을 직접 지정하는 항목과 외부 Spring 설정 파일을 확인합니다. 배포한 브랜치·커밋에 현재 `application.yml`의 환경변수 연결이 포함되어 있는지도 확인합니다.

`false`를 사용하면 서비스 키는 필수가 아닙니다. `OPENAI_API_KEY`는 실제 AI 호출에만 별도로 필요합니다. 문제 확인 시에는 비밀 키나 전체 환경변수 목록을 로그에 출력하지 마세요.

### EvaluationStore 빈을 찾지 못해 시작이 실패할 때

`EvaluationController required a bean of type 'EvaluationStore' that could not be found`는 평가 기능은 활성화됐지만 저장소 빈이 등록되지 않았다는 의미입니다. 현재 저장소 선택값은 정확히 소문자 `file` 또는 `blob`이며, `EVALUATION_STORAGE`를 빈 문자열이나 다른 값으로 지정하면 두 저장소 모두 등록되지 않습니다. 이 변수 외에 `app.evaluation.storage`를 직접 지정하는 설정도 확인하세요.

Railway에서 파일 저장소를 사용할 때는 `EVALUATION_ENABLED=true`, `EVALUATION_STORAGE=file`로 설정하고 staged changes를 배포합니다. 데이터를 유지하려면 Railway Volume을 연결하고 `EVALUATION_DATA_DIRECTORY`를 해당 볼륨 아래의 쓰기 가능한 경로로 지정하세요. 평가 관리 기능이 필요 없다면 `EVALUATION_ENABLED=false`로 끌 수 있습니다. `blob`은 Vercel Blob 구현이며 별도의 저장소와 인증 설정이 필요합니다.

### Railway에서 Excel 샘플을 불러올 수 없을 때

`전달한 샘플 데이터 불러오기`는 서버에 존재하는 파일 또는 이미 가져온 데이터 세트를 읽습니다. 로컬의 `data/evaluation-samples/sample.xls`는 Git과 Docker 이미지에서 제외되므로 Railway 배포에는 자동으로 포함되지 않습니다. 로컬 IntelliJ 샘플 경로를 환경변수로 지정해도 Railway에서 해당 파일을 읽을 수 없습니다.

`EVALUATION_SAMPLE_UNAVAILABLE`가 표시되면 평가 화면의 **데이터 새로 가져오기 → Excel 또는 백업 ZIP**에서 PC의 `.xls` 또는 `.xlsx` 파일을 선택하고 **데이터 가져오기**를 누르세요. 최대 32MB이며 3MB를 넘는 Excel은 1MB 조각으로 전송됩니다. 가져온 데이터의 재배포 후 보존에는 파일 저장소 경로에 연결한 Railway Volume이 필요합니다.

## API

`POST /api/v1/coupang/purchase-options/infer`로 다음 JSON을 보냅니다. `allowedPurchaseOptions`는 카테고리에서 허용하는 구매옵션명 목록입니다. AI는 이 목록에서 원본에 근거해 추출할 수 있는 항목만 선택하며, 모든 이름을 채울 필요는 없습니다.

```json
{
  "goodsId": "68535109",
  "goodsName": "[아이그너]아이그너 레터링 자카드 니트탑",
  "categoryName": "스포츠/레저>스포츠패션/슈즈/아웃도어>스포츠의류(여성)긴팔",
  "allowedPurchaseOptions": [
    "패션의류/잡화 사이즈",
    "색상"
  ],
  "productNoticeText": "1. 제품 소재 : 소재 : 비스코스 레이온 47% + 폴리에스터 27% + 나일론 22% + 폴리우레탄 4%\n2. 색상 : 블랙\n3. 치수 : S(90) / M(95) / L(100) /XL(105)\n4. 제조자,수입품의 경우 수입자를 함께 표기 : ㈜엘케이플래닝 OEM\n5. 제조국: 베트남\n6. 세탁방법 및 취급시 주의사항: 단독손세탁\n7. 제조연월: 2025년 07월\n8. 품질보증기준: 관련 법 및 소비자 분쟁 해결 기준을 따름\n9. A/S 책임자와 전화번호: 유닉유니온/ 070-8656-3977",
  "options": [
    {
      "optionId": "1",
      "optionName1": "블랙/90"
    },
    {
      "optionId": "2",
      "optionName1": "블랙/95"
    },
    {
      "optionId": "3",
      "optionName1": "블랙/100"
    },
    {
      "optionId": "4",
      "optionName1": "블랙/105"
    }
  ]
}
```

응답의 `optionMappings`는 단품 ID, 원본 이름, 구매옵션명, 추출한 값을 각각 보여줍니다. `items`는 단품별 결과입니다. 위 예제의 첫 단품은 `{"optionId":"1","purchaseOptions":{"패션의류/잡화 사이즈":"90","색상":"블랙"}}`처럼 매핑할 수 있습니다. 값의 의미와 수량·근거의 타당성은 AI가 판단하며 서버는 응답 형식과 단품 구조만 검사합니다. 단품의 매핑이 없거나 단품들의 최종 구매옵션 조합이 중복되면 검토가 필요한 결과로 처리합니다.

`productNoticeText`는 필수 입력이며 최대 20,000자입니다. SK스토아의 정보고시 항목명과 값을 공백이나 줄바꿈으로 이어 붙이면 됩니다. 웹 테스트 화면의 **SK스토아 상품정보고시** 입력란에 그대로 붙여 넣을 수 있으며, 쿠팡 정보고시 항목 목록은 필요하지 않습니다. 정보고시가 누락되거나 null, 빈 문자열 또는 공백뿐이면 HTTP 400의 `INVALID_REQUEST`로 반환합니다. 일반 색상·사이즈는 정보고시에만 있는 값으로 단품 옵션을 채우지 않으며, 충돌하거나 모호한 경우 검토가 필요한 결과로 처리합니다. 테스트 모드는 기본 옵션 패턴과 단일상품의 명시된 수량 패턴만 모의 추출합니다. 실제 AI의 의미 판단은 테스트 모드를 끈 상태에서 확인하세요.

키 없이 API를 시험할 때는 `POST /api/v1/coupang/purchase-options/infer?testMode=true`를 사용하세요. 실제 AI 추론은 `OPENAI_API_KEY`가 필요합니다. 응답이 HTTP 200이어도 `success=false`이면 검토가 필요하며, 자동 적용 후보는 `success`와 `autoApplyCandidate`가 모두 `true`인 경우뿐입니다. 같은 판단은 응답의 `resultStatus`(`AUTO_APPLY`, `CONFIRM_REQUIRED`, `REVIEW_REQUIRED`, `TEST_MODE`, `ERROR`) 하나로도 분기할 수 있습니다([API 명세](src/main/resources/static/api-reference.md) 3절). 이 서비스는 상품이나 DB를 직접 수정하지 않습니다.

### 구매옵션별 단위 선택

호출자가 구매옵션명별로 기본단위와 단위 선택지를 `purchaseOptionUnits`에 전달하면, AI가 추출한 숫자에 선택한 단위를 붙여 구매옵션 값을 반환합니다. 서버에 고정된 단위 목록을 등록할 필요는 없습니다. 이 필드는 선택 입력이며 생략하거나 빈 배열로 보내면 기존 방식으로 처리합니다.

`기본단위`는 원문의 단위가 선택지에 없거나 단위를 판단하기 어려울 때 사용하는 값입니다. 선택지에 포함되지 않아도 사용할 수 있습니다. 기존에 표현한 `필수단위`도 이 의미이며, 항상 해당 단위로 반환하거나 환산해야 한다는 뜻은 아닙니다.

기존 요청의 `allowedPurchaseOptions`와 함께 다음 필드를 전달합니다. 숫자형 구매옵션에만 단위를 설정하세요.

```json
{
  "purchaseOptionUnits": [
    {
      "purchaseOptionName": "수량",
      "defaultUnit": "개",
      "unitOptions": ["개", "박스", "세트"]
    }
  ]
}
```

- AI는 원본 옵션명·상품명·상품정보고시를 참고해 전달된 단위 선택지에서 적절한 단위를 선택합니다.
- 숫자가 `6`이고 원문에서 박스 단위가 확인되면 `6박스`로 반환합니다. 세트 단위가 확인되면 `6세트`로 반환합니다.
- 숫자는 `6`으로 판단되지만 단위를 판단하기 어려우면 기본단위를 사용해 `6개`로 반환합니다. 기본단위는 숫자 자체를 추정하는 근거로 사용하지 않습니다.
- 기본단위는 단위 선택지에 없어도 됩니다. 단위 설정의 구매옵션명은 `allowedPurchaseOptions`에 포함되어야 합니다.
- 원문의 단위가 선택지에 없으면 추출한 숫자를 유지하고 기본단위를 붙입니다. 예를 들어 기본단위 `개`, 선택지 `박스·세트`이면 `6박스`는 `6박스`, `6병`은 `6개`로 반환합니다. 이는 출력 단위 표기이며 박스당 개수로 환산하는 계산이 아닙니다. 숫자나 자료의 의미가 충돌하면 AI는 해당 매핑을 생략하고 `certain=false`로 검토를 요청하도록 안내받습니다.

단위 설정은 최대 200개, 각 설정의 단위 선택지는 최대 30개이며 단위는 30자 이내입니다. 구매옵션명·선택지의 중복, 기본단위와 단위 선택지의 앞뒤 공백은 요청 오류로 처리합니다. 서버는 설정된 옵션의 값이 숫자와 선택지 또는 기본단위를 붙인 형식인지 검사하며, `calculation`이 있으면 `outputUnit`도 값의 단위와 일치해야 합니다. 원문에 맞는 단위를 선택했는지와 기본단위 적용의 타당성은 AI가 판단합니다. 단위 설정은 입력 해시에 포함됩니다.

단위 설정은 `purchaseOptionName`을 기준으로 `allowedPurchaseOptions`의 허용 옵션명에 연결됩니다. 예를 들어 허용 옵션명이 `수량`, `색상`이면 `수량`에만 기본단위 `개`와 선택지 `개·박스·세트`를 연결할 수 있으며, `색상`은 단위 설정 없이 사용합니다.

테스트 화면의 **쿠팡 구매옵션명** 표에서 옵션명·기본단위·단위 선택지를 같은 행에 입력합니다. 이름만 입력하면 단위 설정 없이 사용하며, 단위를 설정할 때는 기본단위와 쉼표로 구분한 선택지를 모두 입력합니다. **+ 구매옵션 추가**로 최대 200개 행을 추가할 수 있고, 이름의 중복은 허용하지 않습니다. 옵션명을 바꾸면 같은 행의 단위 설정이 새 이름에 연결되고, 행을 삭제하면 옵션명과 단위 설정이 함께 삭제됩니다. 요청 JSON은 기존 `allowedPurchaseOptions`와 `purchaseOptionUnits` 구조를 유지합니다.

테스트 모드는 단품의 단순 숫자/단위와 단일상품의 명확한 수량 문구만 모의 추출합니다. 일반 문맥에 따른 단위 판단은 테스트 모드를 끄고 실제 AI로 확인하세요.

### 단일상품의 수량 판단

수량·개당 수량·개당 용량·개당 중량은 AI가 판단하고, `calculation`에 연산 종류·단위·근거·구성을 설명합니다. `DIRECT`, `CONVERT`, `SUM`, `PACK_COUNT`, `PACK_CONTENT`는 판단 설명용입니다. 서버는 원문 문구·숫자·단위를 대조하거나 계산을 다시 수행하지 않으며, AI의 값·근거·계산 구조를 그대로 반환합니다.

서버는 AI의 `certain=true`, 전체·개별 매핑 최저 신뢰도 0.80 이상, 응답 형식, 원본 단품 ID, 허용 옵션명, 매핑 누락·중복 및 최종 단품 조합 중복을 확인합니다. 값의 원문 포함 여부, 근거 출처·숫자·단위 일치, 사은품 여부와 계산 결과는 승인 조건으로 검사하지 않습니다. `aiAssessment`와 승인된 `optionMappings`에 AI가 제출한 값과 근거를 보존하며, 출처나 단위를 보정하지 않습니다. 따라서 서버 승인은 AI의 수량 판단이 수학적으로 검증되었다는 의미가 아닙니다.

`calculation=null`인 이전 매핑도 같은 기본 구조 검사를 거칩니다. 테스트 모드는 제한된 패턴으로 모의 추출하며 실제 AI의 의미 판단을 대신하지 않습니다.

[리르 패치 예제](examples/quantity-request.json)는 상품명의 `9박스`와 정보고시의 `1박스: 5매, 총 50패치`에서 `수량=9개`, `개당 수량=50개입`을 반환합니다. 테스트 화면의 **리르 패치 수량 예제**로 모의 결과를 확인할 수 있습니다. 모의 추출은 명시된 패턴만 처리하며 실제 AI의 정확도를 보장하지 않습니다.

[선크림 예제](examples/capacity-request.json)는 상품명·정보고시의 `50ml 7개`, `선크림 50ml`에서 `수량=7개`, `개당 용량=50ml`를 반환합니다. 테스트 화면의 **선크림 용량 예제** 버튼으로 확인할 수 있습니다. 전체 구성의 350ml로 계산하거나 SPF50을 용량으로 사용하지 않습니다.

[김치 세트 예제](examples/weight-request.json)는 `전라도 포기김치 4.2kg + 파김치 1kg`을 `수량=1세트`, `개당 중량=5.2kg`으로 판단합니다. 단품 하나가 `단일상품`이며 상품명에 각 본품의 중량이 `+`로 명확하게 연결된 경우에만 g/kg 환산과 합산을 허용합니다. 사은품·선택 구성·별도 개수·곱셈이 섞인 경우는 제외합니다. AI가 구성과 합계를 판단하며 서버는 제안된 값을 그대로 반환합니다. 테스트 화면의 **김치 세트 중량 예제** 버튼으로 확인할 수 있습니다.

[칫솔 세트 예제](examples/set-request.json)는 정보고시의 `10개 세트`를 근거로 `수량=1세트`, `개당 수량=10매입`을 반환합니다. 이 예제의 내용물 수량 표기는 `N매입`이며, 공통 연산에는 `개입`과 `매입`을 모두 지원합니다. 두 값을 원하면 허용 옵션명에 `개당 수량`과 `수량`을 모두 넣어야 합니다. `수량`만 허용하면 `1세트`만 반환합니다. AI는 정보고시의 세트 문구 또는 색상 5종에 각 2개씩이라는 구성으로 총 10개를 판단할 수 있습니다. 서버는 근거 문구와 숫자의 직접 일치를 요구하지 않습니다. 테스트 화면의 **칫솔 세트 수량 예제** 버튼으로 확인할 수 있습니다.

칫솔 예제에는 구매옵션별 단위 설정도 저장되어 있습니다. `수량`의 기본단위는 `개`, 선택지는 `개·박스·세트`이고, `개당 수량`의 기본단위는 `개`, 선택지는 `개입·롤·매·매입·세트`입니다. **칫솔 세트 수량 예제**를 불러오면 이 설정이 함께 입력되며, 테스트 모드에서도 `수량=1세트`, `개당 수량=10매입`과 `PACK_COUNT`·`PACK_CONTENT` 판단 구조를 확인할 수 있습니다. 테스트 모드 결과는 `success=false`, `autoApplyCandidate=false`로 표시됩니다.

김치 세트 예제에도 단위 설정이 저장되어 있습니다. `수량`의 기본단위는 `개`, 선택지는 `개·박스·세트`이고, `개당 중량`의 기본단위는 `kg`, 선택지는 `kg·g·mg`입니다. **김치 세트 중량 예제**를 불러오면 이 설정이 함께 입력되며, 테스트 모드에서도 `수량=1세트`, `개당 중량=5.2kg`과 `PACK_COUNT`·`SUM` 판단 구조를 확인할 수 있습니다.

선크림 예제에도 단위 설정이 저장되어 있습니다. `수량`의 기본단위는 `개`, 선택지는 `개·박스·세트`이고, `개당 용량`의 기본단위는 `ml`, 선택지는 `ml·L`입니다. **선크림 용량 예제**를 불러오면 이 설정이 함께 입력되며, 테스트 모드에서도 `수량=7개`, `개당 용량=50ml`과 두 값의 `DIRECT` 판단 구조를 확인할 수 있습니다. 350ml의 전체 용량이나 SPF50을 개당 용량으로 사용하지 않습니다.

리르 패치 예제에도 단위 설정이 저장되어 있습니다. `수량`은 기본단위와 선택지를 모두 `개`로 설정하여 원문의 `9박스`를 숫자를 유지한 `9개`로 표시합니다. `개당 수량`의 기본단위는 `개`, 선택지는 `개입·롤·매·매입·세트`입니다. **리르 패치 수량 예제**를 불러오면 이 설정이 함께 입력되며, 테스트 모드에서도 `수량=9개`, `개당 수량=50개입`과 `DIRECT`·`PACK_CONTENT` 판단 구조를 확인할 수 있습니다. 무료체험분은 본품 수량에 포함하지 않습니다.

## 예제

기본 예제는 SK스토아 상품 `68535109`의 아이그너 레터링 자카드 니트탑입니다. 중복 입력을 제외한 `블랙/90`, `블랙/95`, `블랙/100`, `블랙/105` 네 단품과 상품정보고시를 포함합니다. 실제 단품 ID가 제공되지 않아 `optionId`에는 테스트용 `1`~`4`를 부여했습니다. `블랙/90`에서는 사이즈 `90`과 색상 `블랙`을 추출합니다. 정보고시의 `S(90)`를 참고하더라도 원본에 없는 `S`로 바꾸지 않습니다.

서버 실행 후 프로젝트 루트에서 다음을 사용할 수 있습니다. `examples/ai-agent-service.postman_collection.json`은 같은 요청을 담은 Postman 컬렉션입니다. 기존 `rule-request.json` 파일명은 유지했지만 현재는 모의 추출 예제입니다.

```powershell
.\examples\call.ps1 -TestMode
.\examples\call.ps1 -Example ai
.\examples\call.ps1 -Example uncertain -TestMode
.\examples\call.ps1 -Example quantity -TestMode
.\examples\call.ps1 -Example capacity -TestMode
.\examples\call.ps1 -Example weight -TestMode
```

테스트 페이지 결과에는 **서버 판정**과 **AI 판단 · 서버 승인 전 제안**을 따로 표시합니다. API의 `serverAssessment`는 서버의 반려 이유·신뢰도 기준을, `aiAssessment`는 AI의 확실 판정·설명·제안 값·근거를 제공합니다. 반려된 AI 제안은 검토용이며 자동 적용 결과(`items`, `optionMappings`)에는 포함하지 않습니다.

## 설정과 검증

| 설정 | 기본값 또는 용도 |
|---|---|
| `OPENAI_API_KEY` | 실제 AI 추론에 필요 |
| `OPENAI_MODEL` | `gpt-4.1-mini` |
| `PORT` | `8081` |
| `SERVER_ADDRESS` | `127.0.0.1` |
| `app.inference.confidence-threshold` | `0.80` |
| `app.inference.coverage-check-enabled` | `true` |
| `app.inference.prompt-version` | `coupang-option-v27` |

신뢰도 기준은 **0.80 이상(0.80 포함)**입니다. AI 전체 신뢰도와 모든 개별 매핑 신뢰도의 최솟값이 기준 이상이고, `certain=true`이며 서버의 응답 형식·단품 검증을 통과하면 `success=true`, `autoApplyCandidate=true`로 반환합니다. 전체 신뢰도가 0.80이어도 개별 매핑이 0.80 미만이거나 다른 검증에 실패하면 반려됩니다. 반려 원인은 `serverAssessment.decisionCode`와 `validationErrors`에서 확인할 수 있습니다. 단, `사이즈`, `모델명/품번`, `개당 캡슐/정`, `침구류사이즈`가 허용된 상품은 검증을 통과해도 `autoApplyCandidate=false`(`ACCEPTED_REVIEW_POLICY`)로 반환합니다. `수량`, `패션의류/잡화 사이즈`, `여성위생용품 사이즈`가 허용됐는데 값이 빠진 단품이 있어도 같습니다(서버가 채운 단일상품 수량=1개는 제외). 원문 수량 표기가 두 구성의 합산(`x5 + … x5`)이거나, 한 포장 판매(`4P세트`, `(1박스)`, `한봉지`)인데 수량이 1이 아닐 때도 `수량`을 사람 확인 대상으로 보류합니다. `90롤(3팩)`의 전체 개수를 팩당 개수로 냈거나 `30봉(1박스)`에서 한 봉의 무게를 박스의 `개당 중량`으로 냈을 때는 해당 개당 옵션을 보류합니다. AI 값은 응답에 남아 있으므로 사람이 확인한 뒤 적용합니다.

Java 17과 Maven이 설정된 환경에서 `mvn test`로 요청 검증, 모의 추출, AI 응답 검증 및 API 테스트를 실행할 수 있습니다.
