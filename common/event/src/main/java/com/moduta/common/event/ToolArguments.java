package com.moduta.common.event;

import org.springframework.boot.ApplicationArguments;

/** 한 번 돌고 끝나는 도구의 실행 인자를 확인한다. Spring은 모르는 옵션과 값이 빠진 옵션을 조용히 넘긴다. */
public final class ToolArguments {

    /** {@code --logging.level.root=INFO}처럼 이름에 점이 있는 설정 */
    private static final String SETTING = "--[A-Za-z][\\w-]*\\.[^=]+=.+";

    private ToolArguments() {}

    /**
     * 도구의 옵션과 설정만 있는지 본다.
     *
     * @param options 도구가 받는 옵션의 정규식. 인자 하나 전체와 맞춘다
     * @throws IllegalArgumentException 모르는 인자나 값이 빠진 옵션이 있을 때
     */
    public static void check(ApplicationArguments arguments, String options) {
        String[] all = arguments.getSourceArgs();
        for (int i = 0; i < all.length; i++) {
            if (!all[i].matches(options) && !all[i].matches(SETTING)) {
                // 비밀번호 설정을 잘못 적은 것일 수 있어 내용은 남기지 않는다
                throw new IllegalArgumentException((i + 1) + "번째 인자를 알 수 없거나 값이 빠졌습니다");
            }
        }
    }
}
