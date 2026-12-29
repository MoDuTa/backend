SET LOCAL lock_timeout = '5s';
-- D-RNT-192 현장 작업도 받은 내용의 해시를 저장하므로 설명만 바꾼다
COMMENT ON COLUMN external_request.content_hash IS '받은 내용의 해시. 같은 번호가 다른 내용으로 오면 거절. 신고 처리 결정에는 반드시 있고(D-RNT-178) 현장 작업에도 넣음(D-RNT-192) [F-RNT-07·24]';
