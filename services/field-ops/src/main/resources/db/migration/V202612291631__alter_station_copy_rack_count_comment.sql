-- D-FOP-03. 긴급으로 보는 포화 기준을 수용량 100%에서 400%로 바꾼 것을 컬럼 설명에 맞춘다.
COMMENT ON COLUMN station_copy.rack_count IS '거치대 수. 수용량으로 씀(400% 이상이면 포화 긴급, 재고 기준 상한) [F-FOP-03·09]';
