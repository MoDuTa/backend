import io
import unittest
from source_mapping import public_trips, station_number, standardize


class MappingTest(unittest.TestCase):
    def test_invalid_does_not_hide_valid(self):
        data = "RENT_DT,RTN_DT,RENT_ID,RTN_ID\n2026-01-01,2026-01-02,a,\n2026-01-01,2026-01-02,a,b"
        held, ok = public_trips(io.StringIO(data), "seoul_api", timezone_confirmed=True)
        self.assertEqual((held["line"],held["disposition"],ok["disposition"]),(2,"HELD","REFERENCE"))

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
                        memberDataRef="012/a/records/0193d4e7-1da0-7fa4-a501-f4c7b1632601.json")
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

    def test_pass_exclusion_evidence(self):
        for status in ("ACTIVE", "EXPIRED", "CANCELED", "REFUNDED"):
            row = dict(sourceSystemId="S", legacyMemberId="001", legacyPassId="P",
                       productName="일일권", minutesPerUse="60", validDays="1", passStatus=status,
                       used="false", expiresAt="2026-12-22T10:00:00+09:00",
                       unsupportedConditions='["TIME_LIMIT"]')
            self.assertEqual(row, standardize("PASS", row, {k: k for k in row}, "", number_reused=False))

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

    def test_boundaries(self):
        base = dict(sourceSystemId="SYS", legacyMemberId="1", issueSeq="01")
        def run(kind, **extra):
            row = dict(base, **extra)
            return standardize(kind, row, {k:k for k in row}, "001/")
        rental = dict(fareKrw="0", legacyRentalId="r"*80, bikeNo="B", rentStationId="S", returnStationId="T",
                      startedAt="2026-01-01T00:00Z", endedAt="2026-01-02T00:00Z", endReason="RETURNED")
        self.assertEqual("r"*80, run("RENTAL", **rental)["legacyRentalId"])
        missing = run("RENTAL", **{k:v for k,v in rental.items() if k!="fareKrw"})
        self.assertNotIn("legacyFee", missing)
        self.assertNotIn("legacyFeeUnit", missing)
        self.assertEqual(missing, run("RENTAL", **dict(rental, fareKrw=" ")))
        for flag in ("bikeRetired", "stationRemoved"):
            self.assertEqual("true", run("RENTAL", **dict(rental, **{flag:"true"}))[flag])
        no_station = run("RENTAL", **dict(rental, returnStationId=""))
        self.assertNotIn("returnStationId", no_station)
        self.assertNotIn("returned", no_station)
        for reason in ("RETURNED", "ADMIN_RETURN", "THEFT_CONVERTED", "THEFT_REPORTED", "ADMIN_CLOSED"):
            self.assertNotIn("returned", run("RENTAL", **dict(rental, endReason=reason, returned=" ")))
        for flag, field, old in (("bikeRetired","bikeNo","legacyBikeNo"),("stationRemoved","rentStationId","legacyRentStationId")):
            row = dict(rental, **{flag:"true", field:"", old:"old-001"})
            mapped = run("RENTAL", **row)
            self.assertEqual("old-001", mapped[field])
            self.assertNotIn(old, mapped)
            row[flag] = "false"
            with self.assertRaises(ValueError):
                run("RENTAL", **row)
        self.assertEqual("0", no_station["legacyFee"])
        self.assertEqual("false", run("RENTAL", **dict(rental, returned="false"))["returned"])
        for bad in [dict(bikeRetired="TRUE"),dict(stationRemoved="Y"),dict(returned="unknown"),dict(endReason="X"), dict(fareKrw="-1"), dict(fareKrw="0.1"),
                    dict(legacyRentalId="r"*81), dict(startedAt="2026-01-03T00:00Z"),
                    dict(endedAt="2026-01-02T00:00")]:
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                run("RENTAL", **dict(rental, **bad))
        with self.assertRaises(ValueError):
            run("DROPPED", closeReason="X")
        with self.assertRaises(ValueError):
            run("MEMBER", memberDataRef="001/records/01012345678.json")
        self.assertNotIn("walletSeq", run("WALLET", legacyWalletId="w", sourceRecordId="s", balancePoint="1", walletSeq=" "))
        out = run("PASS", legacyPassId="p", productName="권", minutesPerUse="60", validDays="1",
                  passStatus="ACTIVE", used="false", startedAt="", expiresAt="")
        self.assertFalse({"startedAt","expiresAt"} & out.keys())

    def test_archive(self):
        from source_mapping import archive_copy
        source = io.StringIO("sourceStationId,stationName,담당자,전화번호,비고,other\nA,동문,test,1234,note,y\n")
        out = io.StringIO()
        self.assertEqual(archive_copy("STATION", source, out), 1)
        self.assertEqual(out.getvalue().splitlines(), ["sourceStationId,stationName", "A,동문"])

    def test_wallet_and_payment(self):
        base = dict(sourceSystemId="SYS", legacyMemberId="0001", issueSeq="1")
        wallet = dict(base, balancePoint="50")
        result = standardize("WALLET", wallet, {k:k for k in wallet}, "")
        self.assertEqual((result["legacyWalletId"], result["sourceRecordId"]), ("0001", "0001"))
        pay = dict(base, legacyPaymentId="Q", paidAt="2026-12-01T02:00Z", paidAmount="100", legacyPassId="P", productName="권",
                   paymentMethod="CARD", paymentStatus="REFUNDED", refundedAt="2026-12-02T02:00Z", refundAmount="100")
        self.assertEqual(standardize("PAYMENT", pay, {k:k for k in pay}, ""), pay)
        paid = dict(pay, paymentStatus="PAID", paidAmount="1.1")
        del paid["refundedAt"], paid["refundAmount"]
        for invalid in (paid,dict(pay,paymentStatus="FAILED"),dict(pay,paymentStatus="PAID")):
            with self.subTest(status=invalid["paymentStatus"]), self.assertRaises(ValueError):
                standardize("PAYMENT",invalid,{k:k for k in invalid},"")
        for bad in [dict(paidAt="2026-12-01T02:00"),dict(paidAmount="1.1"),
                    dict(refundedAt="2026-11-01T02:00Z"),dict(refundAmount="101"),
                    dict(refundedAt="2026-12-02T02:00"),dict(refundAmount="1.5")]:
            with self.subTest(bad=bad),self.assertRaises(ValueError):
                standardize("PAYMENT",dict(pay,**bad),{k:k for k in pay},"")
        for status in ("환불","PARTIAL_CANCEL","FAILED","PENDING"):
            row=dict(pay,paymentStatus=status)
            del row["refundAmount"],row["refundedAt"]
            with self.subTest(status=status),self.assertRaises(ValueError):
                standardize("PAYMENT",row,{k:k for k in row},"")
        for status in ("REFUNDED", "PARTIALLY_REFUNDED"):
            for missing in (["refundedAt"], ["refundAmount"], ["refundedAt", "refundAmount"]):
                row = dict(pay, paymentStatus=status)
                for field in missing:
                    del row[field]
                self.assertEqual(standardize("PAYMENT", row, {k:k for k in row}, ""), row)
        for k in pay.keys() - {"legacyPassId", "refundedAt", "refundAmount"}:
            with self.subTest(field=k), self.assertRaises(ValueError):
                standardize("PAYMENT", dict(pay, **{k:""}), {k:k for k in pay}, "")


class PaymentMappingTest(unittest.TestCase):
    def test_completed_payment_without_pass(self):
        row = dict(sourceSystemId="SYS", legacyMemberId="0001", issueSeq="1",
                   legacyPaymentId="0"*80, paidAt="2026-12-01T00:00:00Z", paidAmount="1",
                   productName="권"*100, paymentMethod="CARD", paymentStatus="PAID")
        def convert(data):
            return standardize("PAYMENT", data, {k:k for k in data}, "")
        self.assertEqual(convert(row),row)
        self.assertEqual(convert(dict(row,legacyPassId=" ")),row)
        for paid, refund in [("2026-04-24", "2026-04-24"),
                             ("2026-04-24T14:00Z", "2026-04-24"),
                             ("2026-04-24", "2026-04-23T15:00Z")]:
            mixed = dict(row, paidAt=paid, refundedAt=refund, refundAmount="1", paymentStatus="REFUNDED")
            self.assertEqual(convert(mixed), mixed)
        for change in (dict(paidAt="2026-02-30"),dict(paidAt="2026-04-24T15:00Z", refundedAt="2026-04-24", refundAmount="1", paymentStatus="REFUNDED"),dict(paidAmount="0"),dict(legacyPaymentId=""),dict(legacyPaymentId="X"*81),
                       dict(legacyPassId="P"*81),dict(productName="권"*101),
                       dict(paymentStatus="REFUNDED",refundAmount="0",refundedAt=row["paidAt"])):
            with self.subTest(change=change), self.assertRaises(ValueError):
                convert(dict(row,**change))
