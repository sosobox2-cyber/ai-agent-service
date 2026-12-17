#!/bin/sh
############################################################
# 프로그램명: ai-agent.sh
# 설명: 쿠팡 구매옵션 AI API(ai-agent-service) 시작·종료·상태 확인
# 사용법: ai-agent.sh {start|stop|status}
#
# 환경변수 파일은 배포 ZIP 밖에 둔다. 기본 위치는 /app/partner/coupangai/conf/ai-agent.env 이고
# AI_ENV_FILE 로 바꿀 수 있다. 로그·데이터·PID 는 conf 의 상위 폴더에 두어 재배포해도 유지한다.
############################################################

AI_ENV_FILE="${AI_ENV_FILE:-/app/partner/coupangai/conf/ai-agent.env}"
APP_MARK="-DName=SKSTOA_AiAgentService"
START_WAIT=90
STOP_WAIT=100

if [ ! -r "$AI_ENV_FILE" ]; then
    echo "환경변수 파일을 읽을 수 없습니다: $AI_ENV_FILE"
    exit 1
fi

BIN_DIR=$(cd "$(dirname "$0")" && pwd -P) || exit 1
BASE_DIR=$(cd "$(dirname "$AI_ENV_FILE")/.." && pwd -P) || exit 1
AI_ENV_FILE="$(cd "$(dirname "$AI_ENV_FILE")" && pwd -P)/$(basename "$AI_ENV_FILE")"
LOG_DIR="$BASE_DIR/logs"
PID_FILE="$BASE_DIR/ai-agent.pid"

# 기록된 PID 가 이 서비스일 때만 실행 중으로 본다. 재부팅 뒤 같은 번호를 쓰는 다른 프로세스를 건드리지 않는다.
running_pid() {
    [ -s "$PID_FILE" ] || return 1
    PID=$(cat "$PID_FILE")
    case "$PID" in ''|*[!0-9]*) return 1 ;; esac
    [ -r "/proc/$PID/cmdline" ] || return 1
    tr '\0' ' ' < "/proc/$PID/cmdline" | grep -q -e "$APP_MARK"
}

# 로그의 마지막 시작 완료 줄. 시작 전과 달라지면 이번 시작이 끝난 것이다.
# 날짜가 바뀌면 시작하면서 로그 파일이 새로 나뉘므로 횟수로 비교하지 않는다.
last_started() {
    grep -s "Started AiAgentServiceApplication" "$LOGGING_FILE_NAME" | tail -n 1
}

start() {
    if running_pid; then
        echo "이미 실행 중입니다 (pid $PID)"
        return 0
    fi

    # 파일의 값을 자식 프로세스 환경변수로 전달한다. 비밀값은 명령줄 인자에 넣지 않는다.
    set -a
    . "$AI_ENV_FILE" || return 1
    set +a

    JAVA="$AI_JAVA_HOME/bin/java"
    if [ -z "$AI_JAVA_HOME" ] || [ ! -x "$JAVA" ]; then
        echo "AI_JAVA_HOME 에 Java 17 설치 경로를 지정하세요."
        return 1
    fi
    if ! "$JAVA" -version 2>&1 | grep -q 'version "17'; then
        echo "Java 17 이 아닙니다: $JAVA"
        return 1
    fi

    set -- "$BIN_DIR"/ai-agent-service-*.jar
    if [ $# -ne 1 ] || [ ! -f "$1" ]; then
        echo "$BIN_DIR 에 ai-agent-service JAR 이 하나만 있어야 합니다."
        return 1
    fi
    JAR="$1"

    umask 027
    mkdir -p "$LOG_DIR" || return 1
    # 상대경로 설정(logs/, data/)도 ZIP 밖의 공용 폴더를 가리키게 한다.
    cd "$BASE_DIR" || return 1

    # 크기별로 나뉘는 파일 로그만 쓴다. 콘솔 출력은 파일이 계속 커지므로 끈다.
    LOGGING_FILE_NAME="${LOGGING_FILE_NAME:-$LOG_DIR/ai-agent.log}"
    LOGGING_THRESHOLD_CONSOLE="${LOGGING_THRESHOLD_CONSOLE:-OFF}"
    export LOGGING_FILE_NAME LOGGING_THRESHOLD_CONSOLE

    BEFORE=$(last_started)
    echo "시작합니다: $JAR"
    # AI_JAVA_OPTS 는 여러 옵션을 공백으로 나누기 위해 따옴표 없이 쓴다.
    nohup "$JAVA" $APP_MARK -Xms256m -Xmx512m -Dfile.encoding=UTF-8 $AI_JAVA_OPTS \
        -jar "$JAR" > "$LOG_DIR/start.out" 2>&1 < /dev/null &
    PID=$!
    echo "$PID" > "$PID_FILE"

    WAITED=0
    while [ "$WAITED" -lt "$START_WAIT" ]; do
        if ! kill -0 "$PID" 2>/dev/null; then
            rm -f "$PID_FILE"
            echo "시작에 실패했습니다. $LOGGING_FILE_NAME 과 $LOG_DIR/start.out 을 확인하세요."
            return 1
        fi
        NOW=$(last_started)
        if [ -n "$NOW" ] && [ "$NOW" != "$BEFORE" ]; then
            echo "시작했습니다 (pid $PID)"
            return 0
        fi
        sleep 1
        WAITED=$((WAITED + 1))
    done
    echo "${START_WAIT}초 안에 시작 완료를 확인하지 못했습니다 (pid $PID). $LOGGING_FILE_NAME 을 확인하세요."
    return 1
}

stop() {
    if ! running_pid; then
        echo "실행 중이 아닙니다."
        rm -f "$PID_FILE"
        return 0
    fi

    # 추론 중인 요청이 끝나도록 정상 종료를 요청하고 기다린다.
    echo "종료를 요청했습니다 (pid $PID, 최대 ${STOP_WAIT}초 대기)"
    kill "$PID"
    WAITED=0
    while running_pid && [ "$WAITED" -lt "$STOP_WAIT" ]; do
        sleep 1
        WAITED=$((WAITED + 1))
    done
    if running_pid; then
        echo "시간 안에 끝나지 않아 강제 종료합니다."
        kill -9 "$PID"
        sleep 1
        if running_pid; then
            echo "종료하지 못했습니다 (pid $PID)"
            return 1
        fi
    fi
    rm -f "$PID_FILE"
    echo "종료했습니다."
}

status() {
    if running_pid; then
        echo "실행 중입니다 (pid $PID)"
        return 0
    fi
    echo "실행 중이 아닙니다."
    return 3
}

case "$1" in
    start)  start ;;
    stop)   stop ;;
    status) status ;;
    *)      echo "사용법: $0 {start|stop|status}"; exit 1 ;;
esac
