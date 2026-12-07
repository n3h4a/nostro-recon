package com.n3h4a.recon.parse;

import java.util.ArrayList;
import java.util.List;

import com.n3h4a.recon.model.Day;
import com.n3h4a.recon.model.Money;
import com.n3h4a.recon.model.Side;
import com.n3h4a.recon.model.Statement;
import com.n3h4a.recon.model.StatementEntry;

/**
 * Reads ISO 20022 camt.053 (Bank to Customer Statement), versions 001.02 to 001.13: the XML statement that
 * correspondent banks send for a nostro account. Only BOOKed entries are taken; pending and information-only
 * entries are not part of the balance and must not be reconciled.
 */
public final class Camt053Parser {

    private Camt053Parser() {
    }

    public static List<Statement> parse(String xml) {
        Xml.Element doc = Xml.parse(xml);
        if (!doc.name.equals("Document")) {
            throw new ParseException("Expected a camt.053 <Document>, found <" + doc.name + ">", doc.line);
        }
        Xml.Element bk = doc.child("BkToCstmrStmt");
        if (bk == null) {
            throw new ParseException("Not a camt.053 statement: <BkToCstmrStmt> is missing", doc.line);
        }
        List<Statement> statements = new ArrayList<>();
        for (Xml.Element stmt : bk.all("Stmt")) {
            statements.add(statement(stmt));
        }
        if (statements.isEmpty()) {
            throw new ParseException("The file contains no <Stmt>", bk.line);
        }
        return statements;
    }

    private static Statement statement(Xml.Element stmt) {
        String id = stmt.text("Id");
        String account = stmt.text("Acct", "Id", "IBAN");
        if (account.isEmpty()) {
            account = stmt.text("Acct", "Id", "Othr", "Id");
        }
        String currency = stmt.text("Acct", "Ccy");

        long opening = 0;
        long closing = 0;
        Day openingDate = null;
        Day closingDate = null;
        boolean haveOpening = false;
        boolean haveClosing = false;
        for (Xml.Element bal : stmt.all("Bal")) {
            String type = bal.text("Tp", "CdOrPrtry", "Cd");
            Xml.Element amt = bal.child("Amt");
            if (amt == null) {
                continue;
            }
            String ccy = amt.attributes.getOrDefault("Ccy", currency);
            if (currency.isEmpty()) {
                currency = ccy;
            }
            long value = Money.parse(amt.text(), ccy, false);
            if (bal.text("CdtDbtInd").equals("DBIT")) {
                value = -value;
            }
            Day date = date(bal.child("Dt"));
            if (type.equals("OPBD") || type.equals("PRCD")) {
                opening = value;
                openingDate = date;
                haveOpening = true;
            } else if (type.equals("CLBD")) {
                closing = value;
                closingDate = date;
                haveClosing = true;
            }
        }
        if (!haveOpening || !haveClosing) {
            throw new ParseException("Statement " + id + " needs an opening (OPBD) and a closing (CLBD) balance",
                    stmt.line);
        }

        List<StatementEntry> entries = new ArrayList<>();
        int seq = 0;
        for (Xml.Element n : stmt.all("Ntry")) {
            seq++;
            if (!isBooked(n)) {
                continue;
            }
            Xml.Element amt = n.child("Amt");
            if (amt == null) {
                throw new ParseException("Entry without <Amt>", n.line);
            }
            String ccy = amt.attributes.getOrDefault("Ccy", currency);
            long amount = Money.parse(amt.text(), ccy, false);
            String cd = n.text("CdtDbtInd");
            boolean reversal = n.text("RvslInd").equals("true");
            Side side = cd.equals("CRDT") ? Side.CREDIT : Side.DEBIT;
            Day value = date(n.child("ValDt"));
            Day booking = date(n.child("BookgDt"));
            if (value == null) {
                value = booking;
            }
            if (value == null) {
                throw new ParseException("Entry without a value or booking date", n.line);
            }
            Xml.Element tx = n.path("NtryDtls", "TxDtls");
            String endToEnd = tx == null ? "" : tx.text("Refs", "EndToEndId");
            if (endToEnd.equals("NOTPROVIDED")) {
                endToEnd = "";
            }
            if (endToEnd.isEmpty() && tx != null) {
                endToEnd = tx.text("Refs", "InstrId");
            }
            String servicerRef = n.text("AcctSvcrRef");
            String counterparty = "";
            if (tx != null) {
                // The other party is the debtor of money coming in and the creditor of money going out.
                counterparty = side == Side.CREDIT ? party(tx, "Dbtr") : party(tx, "Cdtr");
            }
            String narrative = tx == null ? "" : tx.text("RmtInf", "Ustrd");
            if (narrative.isEmpty()) {
                narrative = n.text("AddtlNtryInf");
            }
            String family = n.text("BkTxCd", "Domn", "Fmly", "Cd");
            String sub = n.text("BkTxCd", "Domn", "Fmly", "SubFmlyCd");
            String code = family.isEmpty() ? n.text("BkTxCd", "Prtry", "Cd") : family + (sub.isEmpty() ? "" : "/" + sub);
            if (reversal) {
                code = code.isEmpty() ? "REVERSAL" : code + " REVERSAL";
            }
            String entryId = servicerRef.isEmpty() ? id + "-" + seq : servicerRef;
            entries.add(new StatementEntry(entryId, amount, ccy, side, value, booking, endToEnd, servicerRef,
                    counterparty, narrative, code));
        }
        return new Statement(id, account, currency, opening, openingDate, closing, closingDate, entries);
    }

    /** Status is {@code <Sts>BOOK</Sts>} up to version 001.07 and {@code <Sts><Cd>BOOK</Cd></Sts>} from 001.08. */
    private static boolean isBooked(Xml.Element n) {
        Xml.Element sts = n.child("Sts");
        if (sts == null) {
            return true;
        }
        String code = sts.child("Cd") != null ? sts.text("Cd") : sts.text();
        return code.isEmpty() || code.equals("BOOK");
    }

    private static String party(Xml.Element tx, String role) {
        String name = tx.text("RltdPties", role, "Nm");
        if (name.isEmpty()) {
            name = tx.text("RltdPties", role, "Pty", "Nm");
        }
        if (name.isEmpty()) {
            name = tx.text("RltdAgts", role + "Agt", "FinInstnId", "BICFI");
        }
        return name;
    }

    private static Day date(Xml.Element holder) {
        if (holder == null) {
            return null;
        }
        String d = holder.text("Dt");
        if (d.isEmpty()) {
            d = holder.text("DtTm");
        }
        if (d.isEmpty()) {
            d = holder.text();
        }
        return d.isEmpty() ? null : Day.parse(d);
    }
}
