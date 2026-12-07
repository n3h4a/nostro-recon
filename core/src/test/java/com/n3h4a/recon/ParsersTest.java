package com.n3h4a.recon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.n3h4a.recon.model.Day;
import com.n3h4a.recon.model.LedgerEntry;
import com.n3h4a.recon.model.Money;
import com.n3h4a.recon.model.Side;
import com.n3h4a.recon.model.Statement;
import com.n3h4a.recon.model.StatementEntry;
import com.n3h4a.recon.parse.Camt053Parser;
import com.n3h4a.recon.parse.LedgerCsvParser;
import com.n3h4a.recon.parse.Mt940Parser;
import com.n3h4a.recon.parse.ParseException;

class ParsersTest {

    static String resource(String name) throws IOException {
        try (InputStream in = ParsersTest.class.getResourceAsStream("/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void readsCamt053() throws IOException {
        List<Statement> statements = Camt053Parser.parse(resource("camt053-small.xml"));
        assertThat(statements).hasSize(1);
        Statement s = statements.get(0);
        assertThat(s.account).isEqualTo("DE89370400440532013000");
        assertThat(s.currency).isEqualTo("EUR");
        assertThat(s.openingBalance).isEqualTo(100_000_000L);
        assertThat(s.closingBalance).isEqualTo(101_247_450L);
        assertThat(s.closingDate).isEqualTo(Day.of(2026, 12, 4));
        assertThat(s.entries).hasSize(3); // the pending entry is not part of the statement balance
        StatementEntry in = s.entries.get(0);
        assertThat(in.side).isEqualTo(Side.CREDIT);
        assertThat(in.amount).isEqualTo(1_500_000L);
        assertThat(in.reference).isEqualTo("INV-2026-0042");
        assertThat(in.counterparty).isEqualTo("Muller & Sohn GmbH");
        assertThat(in.typeCode).isEqualTo("RCDT/ESCT");
        StatementEntry out = s.entries.get(1);
        assertThat(out.side).isEqualTo(Side.DEBIT);
        assertThat(out.counterparty).isEqualTo("Acme Supplies SA");
        assertThat(s.entries.get(2).typeCode).isEqualTo("MDOP/CHRG");
        assertThat(s.entries.get(2).narrative).isEqualTo("Account maintenance charges November");
        assertThat(s.integrityDifference()).isZero();
    }

    @Test
    void readsMt940ToTheSameStatement() throws IOException {
        Statement camt = Camt053Parser.parse(resource("camt053-small.xml")).get(0);
        Statement mt = Mt940Parser.parse(resource("mt940-small.txt")).get(0);
        assertThat(mt.account).isEqualTo(camt.account);
        assertThat(mt.openingBalance).isEqualTo(camt.openingBalance);
        assertThat(mt.closingBalance).isEqualTo(camt.closingBalance);
        assertThat(mt.entries).hasSize(3);
        for (int i = 0; i < 3; i++) {
            assertThat(mt.entries.get(i).amount).isEqualTo(camt.entries.get(i).amount);
            assertThat(mt.entries.get(i).side).isEqualTo(camt.entries.get(i).side);
            assertThat(mt.entries.get(i).valueDate).isEqualTo(camt.entries.get(i).valueDate);
            assertThat(mt.entries.get(i).bankReference).isEqualTo(camt.entries.get(i).bankReference);
        }
        assertThat(mt.entries.get(0).reference).isEqualTo("INV-2026-0042");
        assertThat(mt.entries.get(0).counterparty).isEqualTo("Muller und Sohn GmbH");
        assertThat(mt.entries.get(2).reference).isEmpty(); // NONREF
        assertThat(mt.entries.get(2).typeCode).isEqualTo("CHG");
        assertThat(mt.integrityDifference()).isZero();
    }

    @Test
    void mt940ReversalsAndYearRollover() {
        String text = """
                :20:X
                :25:ACC1
                :60F:C261231EUR100,00
                :61:2701011231RC10,00NTRFREF1//B1
                :61:270101RD5,00NTRFREF2//B2
                :62F:C270101EUR95,00
                """;
        Statement s = Mt940Parser.parse(text).get(0);
        assertThat(s.entries.get(0).side).isEqualTo(Side.DEBIT);
        assertThat(s.entries.get(0).bookingDate).isEqualTo(Day.of(2026, 12, 31));
        assertThat(s.entries.get(1).side).isEqualTo(Side.CREDIT);
        assertThat(s.integrityDifference()).isZero();
    }

    @Test
    void readsLedgerCsv() {
        String csv = """
                id,value_date,currency,amount,side,reference,counterparty,narrative
                L1,2026-12-04,EUR,15000.00,DR,INV-2026-0042,"Muller & Sohn, GmbH","Invoice ""42""\"
                L2,2026-12-04,EUR,"2,500.00",CR,PAY-778812,Acme Supplies SA,
                L3,2026-12-04,EUR,-10.00,DR,ADJ-1,,reversed sign means CR
                """;
        List<LedgerEntry> rows = LedgerCsvParser.parse(csv);
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).counterparty).isEqualTo("Muller & Sohn, GmbH");
        assertThat(rows.get(0).narrative).isEqualTo("Invoice \"42\"");
        assertThat(rows.get(0).signedAsStatement()).isEqualTo(1_500_000L);
        assertThat(rows.get(1).amount).isEqualTo(250_000L);
        assertThat(rows.get(1).signedAsStatement()).isEqualTo(-250_000L);
        assertThat(rows.get(2).side).isEqualTo(Side.CREDIT);
    }

    @Test
    void clearErrorsForBadFiles() {
        assertThatThrownBy(() -> LedgerCsvParser.parse("id,amount\n1,2\n"))
                .isInstanceOf(ParseException.class).hasMessageContaining("value_date");
        assertThatThrownBy(() -> LedgerCsvParser.parse(
                "id,value_date,currency,amount,side\nL1,2026-12-04,EUR,10.00,XX\n"))
                .isInstanceOf(ParseException.class).hasMessageContaining("line 2").hasMessageContaining("DR or CR");
        assertThatThrownBy(() -> Camt053Parser.parse("<Document><Other/></Document>"))
                .hasMessageContaining("BkToCstmrStmt");
        assertThatThrownBy(() -> Camt053Parser.parse("<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><Document/>"))
                .hasMessageContaining("DOCTYPE");
        assertThatThrownBy(() -> Mt940Parser.parse(":20:X\n:25:A\n:60F:C261203EUR1,00\n:61:garbage\n:62F:C261203EUR1,00\n"))
                .hasMessageContaining(":61:garbage");
    }

    @Test
    void moneyIsExactInMinorUnits() {
        assertThat(Money.parse("1234.56", "EUR", false)).isEqualTo(123_456L);
        assertThat(Money.parse("1234,5", "EUR", true)).isEqualTo(123_450L);
        assertThat(Money.parse("1500", "JPY", false)).isEqualTo(1_500L);
        assertThat(Money.parse("1.250", "KWD", false)).isEqualTo(1_250L);
        assertThat(Money.parse("10.500", "EUR", false)).isEqualTo(1_050L);
        assertThatThrownBy(() -> Money.parse("10.505", "EUR", false)).hasMessageContaining("more decimals");
        assertThat(Money.format(-5, "EUR")).isEqualTo("-0.05");
        assertThat(Money.display(123_456_789L, "EUR")).isEqualTo("1,234,567.89");
        assertThat(Money.display(1_500L, "JPY")).isEqualTo("1,500");
    }

    @Test
    void businessDays() {
        Day fri = Day.of(2026, 12, 4);
        assertThat(fri.dayOfWeek()).isEqualTo(5);
        assertThat(fri.plusBusinessDays(1)).isEqualTo(Day.of(2026, 12, 7)); // Monday
        assertThat(fri.businessDaysUntil(Day.of(2026, 12, 8))).isEqualTo(2);
        assertThat(Day.of(2026, 12, 8).businessDaysUntil(fri)).isEqualTo(-2);
        assertThat(Day.of(2026, 12, 5).businessDaysUntil(Day.of(2026, 12, 7))).isEqualTo(1); // Saturday to Monday
        assertThat(fri.businessDaysUntil(Day.of(2026, 12, 18))).isEqualTo(10);
        // the O(1) formula agrees with counting weekdays one by one
        for (int start = 0; start < 60; start++) {
            Day a = Day.of(2026, 1, 1).plusDays(start);
            for (int len = 0; len < 40; len++) {
                Day b = a.plusDays(len);
                int count = 0;
                for (Day d = a; d.compareTo(b) < 0; d = d.plusDays(1)) {
                    if (!d.plusDays(1).isWeekend()) {
                        count++;
                    }
                }
                assertThat(a.businessDaysUntil(b)).as(a + " to " + b).isEqualTo(count);
            }
        }
        assertThat(Day.parse("2024-02-29").toString()).isEqualTo("2024-02-29");
        assertThat(Day.parse("2026-12-04T10:00:00").toString()).isEqualTo("2026-12-04");
        assertThatThrownBy(() -> Day.of(2026, 2, 29)).isInstanceOf(IllegalArgumentException.class);
        for (int e = -800_000; e < 800_000; e += 997) { // round trip over ~4,400 years
            Day d = Day.ofEpoch(e);
            assertThat(Day.of(d.year(), d.month(), d.dayOfMonth()).epochDay).isEqualTo(e);
        }
    }
}
