# Sprigs ausprobieren

Diese Demo arbeitet mit erfundenen Personen. **Bitte keine privaten Daten eingeben.** Alle Änderungen bleiben im geöffneten Tab. Beim Neuladen wird der Ausgangszustand wiederhergestellt. Es werden keine Nachrichten an echte Personen gesendet.

## Personen, Gruppen und Themen

In der linken Seitenleiste findest du **Kontaktanfragen**, **Personen** und **Gruppen**. Auf dem Handy öffnest du die Leiste über das Menü oben links. Mit dem Pfeil neben einem Namen blendest du die Themen ein oder aus, ohne das Gespräch zu wechseln. Du kannst nach Personen, Gruppen und Themen suchen. Mit **⌘K** auf dem Mac oder **Strg+K** auf anderen Rechnern springst du zur Suche.

Die markierte Zeile und die Überschrift zeigen das aktuelle Gespräch. Deine Nachrichten stehen rechts auf dunkelbraunem Hintergrund. Antworten stehen links auf hellem Hintergrund.

Jede Person oder Gruppe steht nur einmal in der Chatliste. **Allgemein** ist für den Alltag gedacht. Jedes **Thema** hat einen eigenen Verlauf und einen eigenen Entwurf. In einer Gruppe können alle Mitglieder jedes Thema sehen. Für ein privates Gespräch verbindet ihr euch separat.

### Weiterschreiben oder neue Nachrichten lesen

- Tippe in der Seitenleiste oder über den Nachrichten auf den **Namen**. Du gelangst zum zuletzt bearbeiteten Entwurf bei dieser Person oder Gruppe. Ein Stift markiert jeden Entwurf. Reine Leerzeichen zählen nicht.
- Ohne Entwurf öffnet sich die **neueste ungelesene Nachricht** aus Allgemein oder einem sichtbaren Thema. Ist alles gelesen, öffnet sich **Allgemein**.
- Die **Zahl neben dem Namen** zeigt alle ungelesenen Nachrichten an. Tippe auf die Zahl, um direkt zur neuesten zu springen. Deine Entwürfe bleiben erhalten. Die Demo markiert nur das geöffnete Gespräch als gelesen.
- Über die Zeile **Allgemein** gelangst du jederzeit direkt dorthin.

## Themen und Entwürfe

1. Beginne als Alex. Schreibe im Thema **Drinks next week** einen Entwurf. Wechsle zu **Job hunting** und sende eine Testnachricht. Öffne dazu auf dem Handy das Menü oben links.
2. Tippe auf **Hans Weber**, um deinen Entwurf fortzusetzen. Über **Neues Thema** unter einem Namen in der Seitenleiste oder über **Mehr → Neues Thema** kannst du ein Thema mit Titel und erster Nachricht anlegen.
3. Öffne **Mehr → Demo-Einstellungen → Ansicht als Alex** und wähle Hans. Öffne den Chat mit Alex, wechsle zu Job hunting und antworte.
4. Das Glockensymbol schaltet ein Thema stumm. Ungelesene Nachrichten zählen weiterhin zur Gesamtzahl neben dem Namen. Die Demo sendet keine Gerätebenachrichtigungen.

## Eine Gruppe ausprobieren

1. Als Alex unter **Kontaktanfragen** die Anfrage von Jo annehmen.
2. **Book club → Mehr → Mitglied einladen** öffnen und Jo auswählen. Nur Alex als Eigentümer kann einladen. Die anderen stimmen nicht ab.
3. Zu Jo wechseln und unter **Kontaktanfragen** auf **Beitreten** tippen. Jo sieht die Namen der Themen und neue Nachrichten, aber keinen alten Verlauf.
4. Hans kann Jo nur dann privat schreiben, wenn beide separat eine Kontaktanfrage bestätigt haben. Ein Beitritt zur Gruppe allein genügt nicht.
5. Über **+** neben **Gruppen** kannst du eine eigene Gruppe anlegen.

Tippe auf eine Nachricht, um sie für dich zu löschen. Eigene Nachrichten kannst du verschieben oder zurückrufen. In einem direkten Chat sperrt **Kontakt blockieren** in dieser Demo auch gemeinsame Gruppen. Die Demo-Einstellungen trennen Privat und Arbeit. Über das Globussymbol wechselst du die Sprache.

Biometrie, versteckte Chats, echte Benachrichtigungen, Medien und Ende-zu-Ende-Verschlüsselung sind geplant. Diese Demo bietet dafür noch keinen Schutz.

## Native Demo

Die Android-App und der Apple-Quellcode verwenden das Testpostfach von Alex. Nur im Browser kannst du die Person wechseln. Beim Beenden des App-Prozesses gehen alle Änderungen verloren.

1. Wähle **Privat** oder **Arbeit**. Klappe die Themen mit dem Pfeil auf oder suche nach **August picks**.
2. Beginne in **Drinks next week** einen Entwurf. Wähle unter Android **Neues Thema** oder auf Apple-Geräten das Stiftsymbol. Prüfe den Empfänger. Gib einen Namen und eine erste Nachricht ein und tippe auf **Senden**. In einer Gruppe sehen alle Mitglieder das Thema.
3. Mit der Glocke schaltest du das Gespräch stumm. Der Name führt zum letzten Entwurf, die Zahl daneben zur neuesten ungelesenen Nachricht.

## Relay-Test

Verwende nur erfundene Texte. Du brauchst den [lokalen Testserver und zwei Testgeräte](ENGINEERING.md#two-device-relay-test). Der Test läuft getrennt vom Beispielpostfach. Die iOS-App muss noch auf einem Mac getestet werden.

1. Öffne auf beiden Geräten **Relay-Test**. Gib auf jedem Gerät einen anderen geheimen Einrichtungscode vom Testserver ein. Tippe auf **Mit Relay verbinden**.
2. Vergleicht alle acht Gruppen des nun angezeigten Codes persönlich oder über einen vertrauten Anruf. **Bei Abweichung abbrechen.** Stimmen die Codes überein, tippt beide auf **Codes gleich · Bestätigen**.
3. Lass das Thema für **Allgemein** leer und sende eine Testfrage. Antworte vom anderen Gerät mit einem Thema. Beide Texte erscheinen mit ihrem jeweiligen Thema im selben Verlauf. Pro Richtung sind bis zu 30 Texte möglich.
4. Lass beide Bildschirme geöffnet. **Abrufen** aktualisiert den Verlauf und wiederholt fehlgeschlagene Übertragungen. Eine gesendete Nachricht bestätigt die Annahme durch den Server.
5. **Beenden** verwirft den lokalen Verlauf und die Schlüssel. Beende den Test auf beiden Geräten und stoppe den Server mit der Eingabetaste. Für einen neuen Test brauchst du neue Einrichtungscodes.
