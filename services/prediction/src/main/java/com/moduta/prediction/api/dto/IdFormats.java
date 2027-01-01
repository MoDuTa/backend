package com.moduta.prediction.api.dto;

/** 요청으로 받는 번호의 형식 */
public final class IdFormats {

    /** 대여소 번호({@code {지자체 번호}-{UUIDv7}})와 센터 번호(UUIDv7). 길이만 보면 DB가 받지 않는 글자가 들어온다 */
    public static final String ID = "[0-9A-Za-z-]{1,40}";

    private IdFormats() {}
}
