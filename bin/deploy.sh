#!/bin/sh
############################################################
# 프로그램명: deploy.sh
# 설명: 설치 폴더에 올린 배포 ZIP으로 ai-agent-service 교체
# 사용법: deploy.sh            가장 최근 ZIP 배포
#         deploy.sh <ZIP 경로>  지정한 ZIP 배포
#         deploy.sh rollback   바로 전 버전으로 되돌리기
#
# 새 버전이 시작되지 않으면 이전 버전으로 되돌린다. conf·logs·data 는 건드리지 않는다.
############################################################

AI_ENV_FILE="${AI_ENV_FILE:-/app/partner/coupangai/conf/ai-agent.env}"
export AI_ENV_FILE
BASE=$(cd "$(dirname "$AI_ENV_FILE")/.." 2>/dev/null && pwd -P)
CURRENT="$BASE/ai-agent-service"
PREVIOUS="$BASE/ai-agent-service-prev"
FAILED="$BASE/ai-agent-service-failed"
WORK="$BASE/.deploy"

agent() { sh "$CURRENT/bin/ai-agent.sh" "$1"; }
version() { if [ -f "$1/VERSION" ]; then cat "$1/VERSION"; else echo "알 수 없음"; fi; }
fail() { echo "[실패] $1"; exit 1; }

# 이름에 만든 시각이 들어 있어 이름순 마지막이 가장 최근 ZIP 이다.
latest_zip() {
    LATEST=
    for FILE in "$BASE"/ai-agent-service-[0-9]*.zip; do
        [ -f "$FILE" ] && LATEST="$FILE"
    done
    echo "$LATEST"
}

# 서비스를 멈추기 전에 ZIP 을 풀어 확인한다. 여기서 실패하면 실행 중인 버전에 영향이 없다.
prepare() {
    command -v unzip > /dev/null || fail "unzip 명령이 없습니다."
    unzip -tq "$ZIP" > /dev/null 2>&1 || fail "ZIP 이 손상됐거나 아직 다 올라오지 않았습니다: $ZIP"
    rm -rf "$WORK"
    mkdir "$WORK" || fail "설치 폴더에 쓸 수 없습니다: $BASE"
    unzip -q "$ZIP" -d "$WORK" || fail "압축을 풀지 못했습니다."
    set -- "$WORK"/*/bin/ai-agent-service-*.jar
    if [ $# -ne 1 ] || [ ! -f "$1" ]; then fail "ZIP 안에 ai-agent-service JAR 이 하나만 있어야 합니다."; fi
    NEW=$(dirname "$(dirname "$1")")
    [ -f "$NEW/bin/ai-agent.sh" ] || fail "ZIP 안에 ai-agent.sh 가 없습니다."
    chmod +x "$NEW"/bin/*.sh
    echo "$NAME" > "$NEW/VERSION"
}

deploy() {
    if [ -n "$1" ]; then ZIP="$1"; else ZIP=$(latest_zip); fi
    if [ -z "$ZIP" ] || [ ! -f "$ZIP" ]; then fail "배포할 ZIP 이 없습니다. $BASE 에 ai-agent-service-<시각>.zip 을 올리세요."; fi
    NAME=$(basename "$ZIP" .zip)
    [ -f "$CURRENT/bin/ai-agent.sh" ] || fail "설치된 버전이 없습니다: $CURRENT"
    if [ "$(version "$CURRENT")" = "$NAME" ]; then
        echo "이미 배포된 버전입니다: $NAME"
        echo "새 ZIP 을 올렸는지 확인하세요."
        agent status
        return 0
    fi

    echo "[1/4] ZIP 확인: $NAME"
    prepare
    echo "[2/4] 현재 버전 종료"
    agent stop || fail "현재 버전을 종료하지 못해 배포를 멈췄습니다. 폴더는 바꾸지 않았습니다."
    echo "[3/4] 폴더 교체"
    # 이 스크립트가 없던 버전으로 되돌려도 다음 배포를 할 수 있게 한다.
    [ -f "$CURRENT/bin/deploy.sh" ] || cp -p "$NEW/bin/deploy.sh" "$CURRENT/bin/" 2>/dev/null
    rm -rf "$PREVIOUS"
    if ! mv "$CURRENT" "$PREVIOUS"; then
        agent start
        fail "폴더를 바꾸지 못했습니다. 기존 버전을 다시 시작했습니다."
    fi
    if ! mv "$NEW" "$CURRENT"; then
        mv "$PREVIOUS" "$CURRENT" && agent start
        fail "새 폴더를 옮기지 못해 이전 버전으로 되돌렸습니다."
    fi
    rm -rf "$WORK"
    echo "[4/4] 새 버전 시작"
    if agent start; then
        echo "[완료] 배포했습니다: $NAME"
        echo "되돌리기: $CURRENT/bin/deploy.sh rollback"
        return 0
    fi

    echo "새 버전이 시작되지 않아 이전 버전으로 되돌립니다."
    agent stop
    rm -rf "$FAILED"
    if mv "$CURRENT" "$FAILED" && mv "$PREVIOUS" "$CURRENT" && agent start; then
        fail "배포하지 못해 이전 버전으로 되돌렸습니다. 원인은 $BASE/logs/ai-agent.log 를 확인하세요."
    fi
    fail "이전 버전도 시작하지 못했습니다. 지금 서비스가 멈춰 있습니다. $BASE/logs/ai-agent.log 를 확인하세요."
}

# 현재와 이전 버전을 맞바꾼다. 한 번 더 실행하면 원래대로 돌아온다.
rollback() {
    [ -f "$PREVIOUS/bin/ai-agent.sh" ] || fail "되돌릴 이전 버전이 없습니다: $PREVIOUS"
    echo "이전 버전으로 되돌립니다: $(version "$PREVIOUS")"
    agent stop || fail "현재 버전을 종료하지 못했습니다. 폴더는 바꾸지 않았습니다."
    rm -rf "$WORK"
    if mv "$CURRENT" "$WORK" && mv "$PREVIOUS" "$CURRENT" && mv "$WORK" "$PREVIOUS" && agent start; then
        echo "[완료] 되돌렸습니다: $(version "$CURRENT")"
        return 0
    fi
    fail "되돌리지 못했습니다. $BASE 의 폴더와 $BASE/logs/ai-agent.log 를 확인하세요."
}

# 실행 중 이 파일의 폴더가 옮겨지므로 끝까지 읽은 뒤 실행하고 바로 끝낸다.
main() {
    if [ -z "$BASE" ] || [ ! -r "$AI_ENV_FILE" ]; then fail "환경변수 파일을 읽을 수 없습니다: $AI_ENV_FILE"; fi
    case "$1" in
        rollback) cd "$BASE" && rollback ;;
        -*)       echo "사용법: $0 [ZIP 경로|rollback]"; exit 1 ;;
        ''|/*)    cd "$BASE" && deploy "$1" ;;
        *)        ZIP_PATH="$(pwd)/$1"; cd "$BASE" && deploy "$ZIP_PATH" ;;
    esac
}
main "$@"; exit $?
