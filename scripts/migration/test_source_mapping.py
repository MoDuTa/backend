import io
import unittest
from source_mapping import public_trips, station_number, standardize


class MappingTest(unittest.TestCase):
    def test_public_numbers(self):
        self.assertEqual("102", station_number("001", "ST-4", "00102. 역", matched=True))
        self.assertEqual("ST0003", station_number("002", "ST0003", "역", matched=True))
        self.assertIsNone(station_number("002", "ST0003", "역", matched=False))

    def test_three_reference_formats(self):
        for source, head in [
            ("seoul_api", "RENT_DT,RTN_DT,RENT_ID,RTN_ID"),
            ("seoul_csv", "대여일시,반납일시,대여 대여소번호,반납대여소번호"),
            ("daejeon_csv", "대여일시,반납일시,대여_대여소ID,반납_대여소ID"),
        ]:
            raw = head + "\n2026-12-01 10:00,2026-12-01 11:00,0002,0003\n"
            row, = public_trips(io.StringIO(raw), source, timezone_confirmed=True)
            self.assertNotIn("legacyRentalId", row)
            self.assertEqual("0002", row["rentStationRef"])
            self.assertTrue(row["endedAt"].endswith("+09:00"))

    def test_header_collision(self):
        with self.assertRaises(ValueError):
            list(public_trips(io.StringIO("대여 일시,대여일시\n"), "seoul_csv", timezone_confirmed=True))

    def test_new_region_configuration_only(self):
        original = dict(sourceSystemId="SYS", legacyMemberId="0001", issueSeq="01",
                        memberDataRef="012/a/records/one.json")
        renamed = dict(zip("abcd", original.values()))
        self.assertEqual(original, standardize("MEMBER", renamed, dict(zip(renamed, original)), "012/a/"))
        with self.assertRaises(ValueError):
            standardize("MEMBER", renamed, dict(zip(renamed, original)), "001/a/")
        with self.assertRaises(ValueError):
            standardize("MEMBER", dict(renamed, phone=""), dict(zip(renamed, original)), "012/a/")

    def test_money(self):
        base = dict(sourceSystemId="SYS", legacyMemberId="0001", issueSeq="01")
        for kind, extra, unit in [("WALLET", dict(legacyWalletId="w", sourceRecordId="r", balancePoint="0.0025"), "POINT"),
                                  ("RENTAL", dict(legacyRentalId="r", fareKrw="0", bikeNo="B1",
                                                  rentStationId="S1", returnStationId="S2", endReason="RETURNED",
                                                  startedAt="2026-01-01T01:00:00Z", endedAt="2026-01-01T02:00:00Z"), "KRW")]:
            row = dict(base, **extra)
            self.assertIn(unit, standardize(kind, row, {k:k for k in row}, "").values())
        for bad in ["-1", "12.00001", "1e2"]:
            row = dict(base, legacyWalletId="w", sourceRecordId="r", balancePoint=bad)
            with self.assertRaises(ValueError):
                standardize("WALLET", row, {k:k for k in row}, "")

    def test_pass_and_optional_sequence(self):
        row = dict(sourceSystemId="S", legacyMemberId="001", legacyPassId="P",
                   productName="일일권", minutesPerUse="60", validDays="1", passStatus="ACTIVE", used="false")
        mapping = {k: k for k in row}
        self.assertEqual(row, standardize("PASS", row, mapping, "", number_reused=False))
        with self.assertRaises(ValueError):
            standardize("PASS", row, mapping, "")
        for bad in [dict(used="true"), dict(passStatus="UNUSED"), dict(validDays="0")]:
            with self.assertRaises(ValueError):
                standardize("PASS", dict(row, **bad), mapping, "", number_reused=False)
