package radsport;
import java.io.File; import java.nio.file.*; import java.sql.*; import java.util.*;
import de.willuhn.util.ApplicationException;
/** Rundreise mit erfundenen Mitgliedern. Aufruf: AustauschTest <Abzug einer leeren DB> <jdbc-Präfix> */
public class AustauschTest {
  static int ok; static String pre; static String leer;
  static void ist(Object soll,Object hat){ if(!Objects.equals(soll,hat)) throw new AssertionError("erwartet "+soll+", war "+hat); ok++; }
  static void enthaelt(List<String> l,String s){ if(l.stream().noneMatch(x->x.contains(s))) throw new AssertionError("fehlt: "+s+" in "+l); ok++; }
  static String q(Connection c,String s) throws Exception { try(ResultSet r=c.createStatement().executeQuery(s)){ return r.next()?r.getString(1):null; } }
  static void u(Connection c,String s) throws Exception { c.createStatement().executeUpdate(s); c.commit(); }
  static void fehler(String teil, Aktion a) throws Exception { try { a.run(); } catch(ApplicationException e){ if(!e.getMessage().contains(teil)) throw e; ok++; return; } throw new AssertionError("kein Fehler: "+teil); }
  interface Aktion { void run() throws Exception; }
  static Connection db(String name) throws Exception { Connection c=((Driver)Class.forName(pre.contains("h2v2")?"org.h2v2.Driver":"org.h2.Driver").getConstructor().newInstance()).connect(pre+"mem:"+name,props()); c.setAutoCommit(false); return c; }
  static Properties props(){ Properties p=new Properties(); p.setProperty("user","jverein"); p.setProperty("password","x"); return p; }
  static void mitglied(Connection c,String name,String vor) throws Exception { u(c,"insert into mitglied(adresstyp,personenart,name,vorname,strasse,ort,plz,beitragsgruppe,iban,eintritt) values(1,'n','"+name+"','"+vor+"','','Altstadt','00000',1,'DE89370400440532013000','2020-01-01')"); }
  static de.willuhn.jameica.security.Wallet wallet() { Map<String,java.io.Serializable> m=new HashMap<>();
    return org.mockito.Mockito.mock(de.willuhn.jameica.security.Wallet.class, i->{ switch(i.getMethod().getName()){ case "get": return m.get(i.getArgument(0)); case "set": m.put(i.getArgument(0),i.getArgument(1)); } return null; }); }
  static File f(Path d,String n){ return d.resolve(n+".radsport").toFile(); }
  public static void main(String[] a) throws Exception {
    leer=Files.readString(Path.of(a[0])); pre=a[1]; Path d=Files.createTempDirectory("rt");
    Connection ks=db("ks"), gf=db("gf"); Datenbank.ersetze(ks,leer); Datenbank.ersetze(gf,leer);
    u(ks,"insert into beitragsgruppe(bezeichnung,betrag,beitragsart) values('Erwachsene',50,0)");
    u(ks,"insert into felddefinition(name,label,datentyp,laenge) values('lizenz_status','Lizenzstatus',1,50)");
    mitglied(ks,"Muster","Max"); mitglied(ks,"Beispiel","Bea"); mitglied(ks,"Tester","Tom"); mitglied(ks,"Weg","Willi");
    u(ks,"insert into konto(nummer,bezeichnung) values('1','Giro')");
    Austausch K=new Austausch(ks,d.resolve("ks"),wallet()), G=new Austausch(gf,d.resolve("gf"),wallet());
    fehler("Passwort",()->K.erstelleKopie(f(d,"k1")));
    fehler("24 Zeichen",()->K.setPasswort("geheim"));
    String pw=Tresor.neuesPasswort(); K.setPasswort(pw); G.setPasswort(pw.toLowerCase().replace("-"," ")); ist(pw,G.getPasswort());
    K.erstelleKopie(f(d,"k1")); ist(true,K.istHauptbestand());
    String roh=new String(Files.readAllBytes(f(d,"k1").toPath()),"ISO-8859-1"); ist(false,roh.contains("Muster")||roh.contains("DE8937"));
    fehler("noch keine",()->G.schreibeAenderungen(f(d,"x")));
    fehler("Kopie des Bestands",()->K.oeffneAenderungen(f(d,"k1")));
    G.uebernehme(G.oeffneKopie(f(d,"k1"))); ist("4",q(gf,"select count(*) from mitglied")); ist(Datenbank.abzug(ks),Datenbank.abzug(gf));
    fehler("nichts geändert",()->G.schreibeAenderungen(f(d,"x")));
    // GF arbeitet
    u(gf,"update mitglied set ort='Neustadt; mit \"Zeichen\"\nund Tab\t\\n', letzteaenderung='2026-12-23' where id=1");
    u(gf,"update mitglied set telefonprivat='' where id=2"); // null -> leer ist keine Änderung
    u(gf,"insert into zusatzfelder(mitglied,felddefinition,feld) values(1,1,'beantragt')");
    u(gf,"insert into zusatzfelder(mitglied,felddefinition,feld) values(2,1,'')");
    mitglied(gf,"Neu","Nora"); mitglied(gf,"Neu","Nils"); u(gf,"update mitglied set zahlerid=5,mandatid='6-1' where id=6"); u(gf,"update mitglied set mandatid='5-1' where id=5");
    u(gf,"insert into zusatzfelder(mitglied,felddefinition,feld) values(5,1,'erwartet')");
    u(gf,"insert into wiedervorlage(mitglied,datum,vermerk) values(1,'2027-01-15','Rückfrage klären')");
    u(gf,"update mitglied set ort='GF-Ort' where id=3"); u(gf,"delete from mitglied where id=4"); u(gf,"update konto set bezeichnung='x'");
    Files.writeString(d.resolve("gefaelscht"),"x");
    G.schreibeAenderungen(f(d,"a1"));
    Austausch falsch=new Austausch(ks,d.resolve("falsch"),wallet()); falsch.setPasswort(Tresor.neuesPasswort()); fehler("dasselbe Passwort",()->falsch.oeffneAenderungen(f(d,"a1")));
    byte[] b=Files.readAllBytes(f(d,"a1").toPath()); b[b.length/2]^=1; Files.write(f(d,"kaputt").toPath(),b); fehler("beschädigt",()->K.oeffneAenderungen(f(d,"kaputt")));
    Files.writeString(f(d,"muell").toPath(),"Hallo"); fehler("keine Austauschdatei",()->K.oeffneAenderungen(f(d,"muell")));
    // Kassierer hat inzwischen gebucht, ein eigenes Mitglied angelegt und Tom geändert
    mitglied(ks,"Kasse","Karl"); u(ks,"update mitglied set ort='KS-Ort' where id=3"); u(ks,"insert into buchung(konto,name,betrag,datum) values(1,'Beitrag',50,'2026-12-23')"); u(ks,"update mitglied set iban='DE02120300000000202051' where id=1");
    Austausch.Eingang e=K.oeffneAenderungen(f(d,"a1")); e.vorschau().forEach(x->System.out.println("  "+x.replace("\n","\\n")));
    enthaelt(e.vorschau(),"Weg, Willi"); enthaelt(e.vorschau(),"Konto"); enthaelt(e.vorschau(),"Lizenzstatus neu beantragt");
    Aenderungen.Ergebnis r=K.uebernehme(e); r.hinweise.forEach(x->System.out.println("  ! "+x));
    ist("Neustadt; mit \"Zeichen\"\nund Tab\t\\n",q(ks,"select ort from mitglied where id=1")); ist("DE02120300000000202051",q(ks,"select iban from mitglied where id=1"));
    ist("KS-Ort",q(ks,"select ort from mitglied where id=3")); enthaelt(r.hinweise,"Auf beiden Rechnern geändert"); enthaelt(r.hinweise,"Neue Mandatsreferenz 7-1 statt 5-1");
    ist("7",q(ks,"select id from mitglied where vorname='Nora'")); ist("6",q(ks,"select id from mitglied where vorname='Nils'")); ist("7",q(ks,"select zahlerid from mitglied where vorname='Nils'"));
    ist("erwartet",q(ks,"select feld from zusatzfelder where mitglied=7")); ist("1",q(ks,"select count(*) from buchung")); ist("4",q(ks,"select id from mitglied where vorname='Willi'")); ist("2",q(ks,"select count(*) from zusatzfelder"));
    fehler("schon übernommen",()->K.oeffneAenderungen(f(d,"a1")));
    // zweite Datei aus derselben Kopie
    u(gf,"update mitglied set ort='Zweitort' where id=1"); u(gf,"update mitglied set email='nora@example.org' where id=5"); u(gf,"delete from wiedervorlage"); u(gf,"update zusatzfelder set feld='erhalten' where mitglied=5"); Thread.sleep(5);
    G.schreibeAenderungen(f(d,"a2")); r=K.uebernehme(K.oeffneAenderungen(f(d,"a2"))); r.hinweise.forEach(x->System.out.println("  ! "+x));
    ist("Zweitort",q(ks,"select ort from mitglied where id=1")); ist("nora@example.org",q(ks,"select email from mitglied where id=7")); ist("erhalten",q(ks,"select feld from zusatzfelder where mitglied=7")); ist("7",q(ks,"select count(*) from mitglied")); enthaelt(r.hinweise,"zurückgenommen"); ist("DE89370400440532013000",q(ks,"select iban from mitglied where id=7"));
    // neue Kopie: angekommene Änderungen ohne Warnung, spätere mit
    K.erstelleKopie(f(d,"k2")); ist(null,G.oeffneKopie(f(d,"k2")).offen()); u(gf,"update mitglied set ort='Spät' where id=2"); ist(true,G.oeffneKopie(f(d,"k2")).offen()!=null);
    G.uebernehme(G.oeffneKopie(f(d,"k2"))); ist(Datenbank.abzug(ks),Datenbank.abzug(gf)); ist(true,G.eigeneAenderungen().liste.isEmpty()&&G.eigeneAenderungen().hinweise.isEmpty());
    // Sicherung zurückholen: Daten und Austauschstand wie vor der zweiten Kopie, und wieder vor
    String nach=Datenbank.abzug(gf); G.stelleWiederHer(G.letzteSicherung()); ist("Spät",q(gf,"select ort from mitglied where id=2")); ist(true,G.eigeneAenderungen().liste.size()>3); Thread.sleep(5);
    G.stelleWiederHer(G.letzteSicherung()); ist(nach,Datenbank.abzug(gf)); ist(true,G.eigeneAenderungen().liste.isEmpty()); Thread.sleep(5);
    String ks1=Datenbank.abzug(ks); K.stelleWiederHer(K.letzteSicherung()); ist("Neustadt; mit \"Zeichen\"\nund Tab\t\\n",q(ks,"select ort from mitglied where id=1")); K.oeffneAenderungen(f(d,"a2")); Thread.sleep(5); K.stelleWiederHer(K.letzteSicherung()); ist(ks1,Datenbank.abzug(ks)); fehler("schon übernommen",()->K.oeffneAenderungen(f(d,"a2")));
    mitglied(gf,"Spaeter","Sara"); ist("8",q(gf,"select id from mitglied where vorname='Sara'")); mitglied(ks,"Kasse","Kim"); ist("8",q(ks,"select id from mitglied where vorname='Kim'"));
    // neue Stammdaten beim GF
    u(gf,"insert into felddefinition(name,label,datentyp,laenge) values('x','X',1,50)"); u(gf,"insert into zusatzfelder(mitglied,felddefinition,feld) values(1,2,'y')"); fehler("Kassierer im Hauptbestand",()->G.schreibeAenderungen(f(d,"x")));
    // LSB-Meldung
    Connection l=db("lsb"); Datenbank.ersetze(l,leer); u(l,"insert into beitragsgruppe(bezeichnung,betrag,beitragsart) values('E',50,0)");
    String[][] ms={{"1975-05-01","w","2020-01-01",null},{"1975-12-31","w","2027-01-01",null},{"1975-01-01","m",null,null},{"2001-02-03","o","2020-01-01","2027-12-31"},{"1990-01-01","m","2027-01-02",null},{"1991-01-01","m","2020-01-01","2026-12-31"}};
    for(String[] x:ms){ mitglied(l,"L","L"); u(l,"update mitglied set geburtsdatum='"+x[0]+"',geschlecht='"+x[1]+"',eintritt="+(x[2]==null?"null":"'"+x[2]+"'")+",austritt="+(x[3]==null?"null":"'"+x[3]+"'")+" where id=(select max(id) from mitglied)"); }
    LsbMeldung lm=new LsbMeldung(l,2027); ist(4,lm.gesamt()); ist(2,lm.anzahl("w")); ist(1,lm.anzahl("k"));
    ist("Fachverband;Jahrgang;Geschlecht;Anzahl\r\n9900;1975;m;1\r\n9900;1975;w;2\r\n9900;2001;k;1\r\n1234;1975;m;1\r\n1234;1975;w;2\r\n1234;2001;k;1\r\n",lm.csv(" 1234 "));
    fehler("vierstellige",()->lm.csv("9900")); fehler("vierstellige",()->lm.csv(""));
    mitglied(l,"Ohne","Otto"); mitglied(l,"Firma",""); u(l,"update mitglied set personenart='j' where name='Firma'"); LsbMeldung l2=new LsbMeldung(l,2027); ist(1,l2.juristisch.size()); enthaelt(l2.fehlend,"Ohne, Otto"); fehler("Bei 1 Mitgliedern",()->l2.csv("1234"));
    u(l,"update mitglied set geburtsdatum='1980-01-01' where name='Ohne'"); ist(5,new LsbMeldung(l,2027).gesamt());
    u(l,"update mitglied set sterbetag='2026-06-01' where name='Ohne'"); ist(4,new LsbMeldung(l,2027).gesamt()); u(l,"update mitglied set sterbetag=null where name='Ohne'");
    for(String falschesDatum:new String[]{"1899-12-31","2027-01-02"}){ u(l,"update mitglied set geburtsdatum='"+falschesDatum+"' where name='Ohne'"); enthaelt(new LsbMeldung(l,2027).fehlend,"Geburtsdatum prüfen"); }
    u(l,"delete from mitglied"); fehler("keine Mitglieder",()->new LsbMeldung(l,2027).csv("1234"));
    // andere Version
    u(ks,"update version set version=999"); fehler("verschiedene Versionen",()->K.oeffneAenderungen(f(d,"a2")));
    ist(true,Files.list(d.resolve("ks")).filter(x->x.toString().contains("sicherung-")).count()==4);
    ist(0L,Files.walk(d).filter(x->x.toString().endsWith(".tmp")).count());
    System.out.println(ok+" Prüfungen ok"); System.exit(0);
  }
}
