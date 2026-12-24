package com.moduta.simulator.domain.device;

/**
 * 단말 키 파일에서 틀린 한 행.
 *
 * @param row 파일의 줄 번호(2부터)
 */
public record KeyFileError(int row, Reason reason) {

    public enum Reason {
        /** 열 두 개가 아니거나 32바이트의 Base64가 아님 */
        FORMAT,
        /** 공개키가 개인키의 짝이 아님 */
        KEY_PAIR_MISMATCH,
        /** 앞 행에 같은 공개키가 있음 */
        DUPLICATED_IN_FILE,
        /** 이미 적재한 공개키 */
        ALREADY_LOADED
    }
}
