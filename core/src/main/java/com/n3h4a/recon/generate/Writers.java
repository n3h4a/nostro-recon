package com.n3h4a.recon.generate;

import java.util.List;

import com.n3h4a.recon.model.Day;
import com.n3h4a.recon.model.LedgerEntry;
import com.n3h4a.recon.model.Money;
import com.n3h4a.recon.model.Side;
import com.n3h4a.recon.model.Statement;
import com.n3h4a.recon.model.StatementEntry;

/** Writes statements and ledgers in the formats the parsers read, so generated scenarios are real files. */
public final class Writers {

    private Writers() {
    }

    /** ISO 20022 camt.053.001.08. */
    public static String camt053(Statement st) {
        StringBuilder b = new StringBuilder();
        String ccy = st.currency;
        b.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        b.append("<Document xmlns=\"urn:iso:std:iso:20022:tech:xsd:camt.053.001.08\">\n");
        b.append("  <BkToCstmrStmt>\n");
        b.append("    <GrpHdr>\n      <MsgId>").append(x(st.statementId)).append("</MsgId>\n");
        b.append("      <CreDtTm>").append(st.closingDate).append("T23:00:00</CreDtTm>\n    </GrpHdr>\n");
        b.append("    <Stmt>\n      <Id>").append(x(st.statementId)).append("</Id>\n");
        b.append("      <CreDtTm>").append(st.closingDate).append("T23:00:00</CreDtTm>\n");
        b.append("      <Acct>\n        <Id><IBAN>").append(x(st.account)).append("</IBAN></Id>\n");
        b.append("        <Ccy>").append(ccy).append("</Ccy>\n      </Acct>\n");
        balance(b, "OPBD", st.openingBalance, ccy, st.openingDate);
        balance(b, "CLBD", st.closingBalance, ccy, st.closingDate);
        for (StatementEntry e : st.entries) {
            b.append("      <Ntry>\n");
            b.append("        <Amt Ccy=\"").append(ccy).append("\">").append(Money.format(e.amount, ccy)).append("</Amt>\n");
            b.append("        <CdtDbtInd>").append(e.side == Side.CREDIT ? "CRDT" : "DBIT").append("</CdtDbtInd>\n");
            b.append("        <Sts><Cd>BOOK</Cd></Sts>\n");
            b.append("        <BookgDt><Dt>").append(e.bookingDate).append("</Dt></BookgDt>\n");
            b.append("        <ValDt><Dt>").append(e.valueDate).append("</Dt></ValDt>\n");
            b.append("        <AcctSvcrRef>").append(x(e.bankReference)).append("</AcctSvcrRef>\n");
            String[] code = e.typeCode.split("/");
            String domain = e.typeCode.startsWith("MDOP") ? "ACMT" : "PMNT";
            b.append("        <BkTxCd><Domn><Cd>").append(domain).append("</Cd><Fmly><Cd>").append(x(code[0]))
                    .append("</Cd><SubFmlyCd>").append(x(code.length > 1 ? code[1] : "OTHR"))
                    .append("</SubFmlyCd></Fmly></Domn></BkTxCd>\n");
            if (e.typeCode.startsWith("MDOP")) {
                b.append("        <AddtlNtryInf>").append(x(e.narrative)).append("</AddtlNtryInf>\n");
            } else {
                b.append("        <NtryDtls><TxDtls>\n");
                b.append("          <Refs><EndToEndId>").append(e.reference.isEmpty() ? "NOTPROVIDED" : x(e.reference))
                        .append("</EndToEndId></Refs>\n");
                if (!e.counterparty.isEmpty()) {
                    String role = e.side == Side.CREDIT ? "Dbtr" : "Cdtr";
                    b.append("          <RltdPties><").append(role).append("><Nm>").append(x(e.counterparty))
                            .append("</Nm></").append(role).append("></RltdPties>\n");
                }
                b.append("          <RmtInf><Ustrd>").append(x(e.narrative)).append("</Ustrd></RmtInf>\n");
                b.append("        </TxDtls></NtryDtls>\n");
            }
            b.append("      </Ntry>\n");
        }
        b.append("    </Stmt>\n  </BkToCstmrStmt>\n</Document>\n");
        return b.toString();
    }

    private static void balance(StringBuilder b, String type, long amount, String ccy, Day date) {
        b.append("      <Bal>\n        <Tp><CdOrPrtry><Cd>").append(type).append("</Cd></CdOrPrtry></Tp>\n");
        b.append("        <Amt Ccy=\"").append(ccy).append("\">").append(Money.format(Math.abs(amount), ccy)).append("</Amt>\n");
        b.append("        <CdtDbtInd>").append(amount >= 0 ? "CRDT" : "DBIT").append("</CdtDbtInd>\n");
        b.append("        <Dt><Dt>").append(date).append("</Dt></Dt>\n      </Bal>\n");
    }

    /** SWIFT MT940 (customer reference truncated to the format's 16 characters). */
    public static String mt940(Statement st) {
        StringBuilder b = new StringBuilder();
        String ccy = st.currency;
        b.append(":20:").append(cut(st.statementId.replace("-", ""), 16)).append('\n');
        b.append(":25:").append(st.account).append('\n');
        b.append(":28C:00001/001\n");
        b.append(":60F:").append(st.openingBalance >= 0 ? 'C' : 'D').append(yymmdd(st.openingDate)).append(ccy)
                .append(Money.format(Math.abs(st.openingBalance), ccy).replace('.', ',')).append('\n');
        for (StatementEntry e : st.entries) {
            String ref = e.reference.isEmpty() ? "NONREF" : cut(e.reference, 16);
            String type = e.typeCode.startsWith("MDOP/CHRG") ? "NCHG" : e.typeCode.startsWith("MDOP/INTR") ? "NINT" : "NTRF";
            b.append(":61:").append(yymmdd(e.valueDate)).append(mmdd(e.bookingDate))
                    .append(e.side == Side.CREDIT ? 'C' : 'D')
                    .append(Money.format(e.amount, ccy).replace('.', ',')).append(type).append(ref)
                    .append("//").append(cut(e.bankReference, 16)).append('\n');
            b.append(":86:");
            if (!e.counterparty.isEmpty()) {
                b.append("/NAME/").append(cut(e.counterparty, 50)).append("/REMI/");
            }
            b.append(cut(e.narrative, 60)).append('\n');
        }
        b.append(":62F:").append(st.closingBalance >= 0 ? 'C' : 'D').append(yymmdd(st.closingDate)).append(ccy)
                .append(Money.format(Math.abs(st.closingBalance), ccy).replace('.', ',')).append('\n');
        b.append("-\n");
        return b.toString();
    }

    /** The ledger export the parser reads. */
    public static String ledgerCsv(List<LedgerEntry> ledger) {
        StringBuilder b = new StringBuilder("id,value_date,currency,amount,side,reference,counterparty,narrative\n");
        for (LedgerEntry e : ledger) {
            b.append(e.id).append(',').append(e.valueDate).append(',').append(e.currency).append(',')
                    .append(Money.format(e.amount, e.currency)).append(',').append(e.side == Side.DEBIT ? "DR" : "CR")
                    .append(',').append(csv(e.reference)).append(',').append(csv(e.counterparty)).append(',')
                    .append(csv(e.narrative)).append('\n');
        }
        return b.toString();
    }

    private static String csv(String v) {
        if (v.indexOf(',') < 0 && v.indexOf('"') < 0 && v.indexOf('\n') < 0) {
            return v;
        }
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }

    private static String x(String v) {
        return v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String cut(String v, int max) {
        return v.length() <= max ? v : v.substring(0, max);
    }

    private static String yymmdd(Day d) {
        String s = d.toString();
        return s.substring(2, 4) + s.substring(5, 7) + s.substring(8, 10);
    }

    private static String mmdd(Day d) {
        String s = d.toString();
        return s.substring(5, 7) + s.substring(8, 10);
    }
}
