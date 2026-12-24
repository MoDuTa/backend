package com.moduta.report.domain.report;

/** D-RPT-15 종료 안내 전달 수단. */
public enum NoticeChannel {
    /** 알림함만(자동 일괄 종료) */
    INBOX,
    /** 알림함과 푸시(뒤늦은 미등록 자전거 거절) */
    INBOX_PUSH
}
