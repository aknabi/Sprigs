# Sprigs ausprobieren

## Sprigs als Web-App

Öffne die sichere Chat-Adresse mit der Endung **/ui/**. Installiere die App möglichst vor der Anmeldung. Die App kann eigene Schlüssel und einen eigenen Posteingang haben. Lösche keine vorhandenen Websitedaten.

- **iPhone oder iPad ab 16.4** · In Safari auf **Teilen → Zum Home-Bildschirm** tippen und gegebenenfalls **Als Web-App öffnen** wählen. Über das neue Symbol starten.
- **Android** · Im Browsermenü **App installieren** oder **Zum Startbildschirm hinzufügen** wählen und die App öffnen.

In den Einstellungen **Hinweise bei geschlossenem Tab erlauben** wählen und Mitteilungen zulassen. Den Posteingang mindestens einmal pro Woche öffnen. Prüfe bei Problemen die Berechtigungen und den Fokusmodus. Android, iOS und das Browserprofil haben jeweils eigene verborgene Chats und PINs. Der Test auf einem iPhone steht noch aus.

Als Inhaber des Dienstes unter **Hinweise verwalten → Browser-Mitteilungen aktivieren** eine Kontaktadresse eintragen. Mit **Testmitteilung senden** prüfst du nur den Verwaltungsbrowser. Bestätige bei Bedarf mit deinem Passkey. Das Ergebnis erscheint unter der Schaltfläche. Jede Person aktiviert Hinweise separat.

## Eine Anfrage freigeben

**Du möchtest beitreten?** Tippe auf **Anfragecode kopieren**. Sende den Code über einen vertrauten privaten Chat an die Person, die den Dienst verwaltet. Tippe nach der Bestätigung auf **Freigabe prüfen**. Teile niemals deine PIN oder einen Anmeldecode.

**Du verwaltest den Dienst?** Füge den ganzen Code unter **Geräte** in die Suche ein und wähle **Prüfen**. Die Kurznummer hilft beim Suchen. Der vollständige Code kennzeichnet das Gerät. Prüfe, von wem du den Code bekommen hast. Ein **Spitzname für das Gerät** hilft deinem Verwaltungsteam und erscheint nicht im Chat. Wähle **Freigeben** oder bei Unsicherheit **Später**. Ablehnen sperrt diese Registrierung dauerhaft.

## Gruppen mit Testdaten ausprobieren

Für Version 0.4 brauchst du ein neues Testprofil und ein separates Relay. Nutzt beide dasselbe Relay und die MLS-Testversion für Android, Apple oder den Browser. Vergleicht vor dem Bestätigen den Sicherheitscode. Unter **Neue Gruppe** wählst du auf Android oder Apple eine Person für einen Zweierchat oder mehrere für eine Gruppe und lässt **Chatten, wenn der Inhaber offline ist** eingeschaltet. Im Browser kannst du MLS auch über die Kontaktdetails starten. Nimm die Einladung an und warte, bis die Einrichtung abgeschlossen ist.

Danach können Mitglieder schreiben, wenn der Gruppeninhaber offline ist. Wähle bei einer unterbrochenen Übertragung dieselbe Datei innerhalb von 15 Minuten erneut. Ist die Zustellung unklar, prüfe vor dem erneuten Senden die Mitglieder. Mit einem MLS-Chat entfällt die Profilübertragung. Verwende ausschließlich erfundene Daten. [Anleitung auf Englisch](FOUNDATION.md).

## Dein Relay auf dem iPhone verwalten

Wähle nach der Einrichtung in der privaten Verwaltung **Passkeys einrichten**. Für den Zugriff über Safari richte einen zweiten DNS-Namen wie `manage.example.org` ein. Beide Namen zeigen direkt auf den Server. Öffne TCP 443 und halte Port 8791 privat. Aktiviere **iPhone-Zugang** nur, wenn die Anmeldeseite über das Internet erreichbar sein soll. Alternativ kannst du mit deinem SSH-Tunnel und localhost auf demselben Gerät arbeiten. Die gewählte Adresse bleibt an die Passkeys gebunden.

Scanne den QR-Code mit der iPhone-Kamera und öffne den Link innerhalb von zehn Minuten in Safari. Über eine SSH-App auf dem iPhone kannst du den ersten Link auch mit `bash sprigs phone` im Installationsordner eines vorbereiteten HTTPS-Servers erzeugen. Prüfe den Hostnamen. Wähle **Passkey erstellen** und anschließend **Passkey bestätigen**. Verwahre den persönlichen Notfallcode offline. Der ursprüngliche Verwaltungsschlüssel funktioniert danach nicht mehr zur Anmeldung.

Als Inhaber bestätigst du das Sperren, erneute Freigeben und Widerrufen eines Geräts jeweils mit deinem Passkey. Unter **Verwaltungsteam** kannst du Personen mit eigenen Passkeys einladen. Wähle **Nur Lesen**, **Zulassung** oder **Inhaber**. Nutze einen vertraulichen Weg für den einmaligen Link. Richte möglichst einen zweiten unabhängigen Inhaber ein. Beende bei Geräteverlust laufende Sitzungen und entferne den betroffenen Passkey. Damit sperrst du auch synchronisierte Kopien. **Notfallcode verwenden** ersetzt deine Schlüssel und trennt das Firmenkonto. Für alte Sicherungen wird ein damals gültiger Notfallcode eines Inhabers benötigt. [Bebilderte Anleitung auf Englisch](ADMINISTRATION.md).

## Eigenes Relay einrichten

Starte im Ordner **Sprigs-Deploy** mit `bash sprigs start` und zeige mit `bash sprigs token` den privaten Verwaltungsschlüssel an. Öffne [die Verwaltung](http://127.0.0.1:8791/admin) und wähle **Entsperren**. Standardmäßig sind zehn Geräte, sieben Tage Aufbewahrung, 512 MiB Dateispeicher und monatlich 50 GiB für Dateidownloads vorgesehen. Nur eingeladene Geräte können beitreten. Teile Einladungen, niemals den Verwaltungsschlüssel.

Für einen neuen DigitalOcean-Server mit Ubuntu 24.04 x86-64 verwende aus dem entpackten Installationspaket `bash droplet IP` auf deinem Rechner. Ersetze IP durch die IPv4-Adresse. Prüfe den SSH-Fingerabdruck und öffne die Verwaltung über den privaten Tunnel. Leite die eigene Domain direkt auf den Server und öffne TCP 443. Prüfe vor **Relay starten** die Adresse, Dateilimits und Dienste. Diese Einstellungen sind anschließend fest. Mit `bash droplet connect IP` öffnest du den Tunnel erneut.

Sichere auf dem Server in `/opt/sprigs` mit `bash sprigs backup` die Daten. Bewahre Archiv und Schlüssel getrennt außerhalb des Servers auf. Die [Anleitung auf Englisch](../deploy/DEPLOY.md) beschreibt Voraussetzungen, Wiederherstellung und Updates. Verwende nur Testdaten.

## Serverauslastung prüfen

In der Relay-Verwaltung findest du unter **Übersicht** oder **System** die **Serverauslastung**. Öffne **Nutzungsdetails**, um CPU, RAM, freien Speicher und den geschätzten Datenversand des laufenden UTC-Monats zu prüfen. Host- und Gruppenwerte können weitere Prozesse einschließen.

Als Inhaber kannst du unter **Monatsziel ändern** einen Zielwert in GiB setzen. Ab 90 % erscheint eine Warnung. Bei null bleibt nur die Anzeige aktiv. Die Warnung unterbricht keine Zustellung. Prüfe für Kosten die Abrechnung deines Anbieters.

## Android ausprobieren

Verwende nur Testnamen und erfundene Nachrichten. Beide Geräte müssen denselben [lokalen Testserver](ENGINEERING.md#android) erreichen. Im privaten Simulator ist er schon eingerichtet. Wähle **Phone A** oder **Phone B**, tippe auf ein Feld, schreibe unten und tippe auf **Insert**. Jedes Gerät hat eine eigene Zwischenablage.

1. Wähle auf beiden Geräten einen Anzeigenamen und tippe auf **Profil erstellen**. Anzeigenamen sind nicht eindeutig. Ein Nutzername im Verzeichnis ist freiwillig.
2. Tippe auf dem ersten Gerät auf **Jemanden einladen**. Teile den Link vertraulich oder notiere den zwölfstelligen Code. Eine einzige andere Installation kann ihn innerhalb von 15 Minuten verwenden.
3. Wähle auf dem zweiten Gerät **Code eingeben** und dann **Anfrage senden**. Beide Namen sind jetzt sichtbar. Vergleicht alle acht Blöcke des längeren Sicherheitscodes persönlich oder über einen vertrauten Anruf. Bei Abweichung abbrechen. Beide müssen zustimmen.
4. Schreibe unter **Allgemein** oder erstelle mit **Neues Thema** und der ersten Nachricht ein Thema. Der Name öffnet den neuesten Entwurf, danach die neueste ungelesene Nachricht, sonst **Allgemein**. Die Zahl überspringt Entwürfe. Der Pfeil zeigt die Themen.
5. Tippe auf eine Nachricht, um zu antworten oder sie lokal zu löschen. Eigene Nachrichten kannst du verschieben oder zurückrufen. Bereits gelesene oder kopierte Inhalte lassen sich nicht zurückholen.

Über **+ → Neue Gruppe** wählst du Kontakte aus. Der Inhaber lädt ein und die eingeladene Person entscheidet. Weitere Mitglieder stimmen nicht ab. Für private Nachrichten ist eine eigene Verbindung erforderlich. Die App des Inhabers muss zur Weiterleitung geöffnet sein.

Über den Namen oben im Chat kannst du suchen, stummschalten, verbergen, entfernen oder blockieren. Entfernen und Blockieren löschen den lokalen Verlauf mit allen Themen und beenden die Verbindung. Blockieren weist auch weitere Anfragen dieses Profils ab. Eine neue Installation hat eine andere Identität. Die Freigabe über dein Profil stellt den Verlauf nicht wieder her.

Unter deinen Initialen findest du die Gerätesperre und **Verborgene Chats**. Die separate PIN hat 6 bis 12 Ziffern. Zusätzliche, andere PINs öffnen ein leeres Postfach. Es gibt keine PIN-Liste und keine Wiederherstellung. Diese Funktion steuert die Anzeige. Sie bietet keinen verlässlichen Schutz vor Zwang oder einer Untersuchung des Geräts. Verborgene Nachrichten erscheinen weder in der Suche noch in Vorschauen oder Zählern.

## Wenn ein Relay pausiert ist

Nachrichten zu einem pausierten Relay können bis zur Freigabe warten oder ablaufen. Andere Kontakte sind weiterhin erreichbar, solange ihre Dienste funktionieren. Behalte dein Profil und frage bei deinem eigenen Betreiber nach. Die Freigabe eines Relays ersetzt niemals die Zustimmung beider Kontakte.

## Einen Dienst prüfen

Tippe unter deinen Initialen auf **Nachrichtendienste** und wähle für eine neue Adresse **Dienst prüfen**. Auf Apple-Geräten findest du die Prüfung beim Einrichten und den Dienst im Profilmenü. Im Browser siehst du die Angaben bei der Anmeldung und in den Einstellungen. Push kann verfügbar sein, bevor das Gerät registriert ist. Die Registrierung garantiert keine rechtzeitige Zustellung. Ohne Push prüft Android bei aktivierten Hintergrundhinweisen regelmäßig. Öffne auf Apple-Geräten die App und lass im Browser den Tab offen.

Unter **Andere Relays anzeigen** siehst du, welche Dienste das Verzeichnis nennt. Eine Suche nach @hans bleibt im gewählten Verzeichnis. Prüfe die Adresse beim Treffer. Wenn ihr eure eigenen Relays behalten könnt, sende Hans eine Kontaktanfrage. Hans wählt **Zum privaten Chat einladen** anstelle einer Antwort. Öffne die Einladung innerhalb von 15 Minuten. Vergleicht alle acht Gruppen des Sicherheitscodes über einen vertrauten Kanal und stimmt beide zu. Jetzt könnt ihr Themen, Dateien und Gruppen nutzen. Jedes Gerät erhält Push über seinen eigenen Dienst.

Erlaubt das Verzeichnis nur eine Anfrage und eine Antwort, braucht ihr für einen dauerhaften Chat einen gemeinsamen Dienst. Ein separat versandter Code gilt nur beim ursprünglichen Dienst. Auf Android kannst du einen zweiten Dienst für neue Gespräche auswählen. Bestehende Chats behalten ihren Dienst.

## Benachrichtigungen und Timer

Wenn eine ungelesene Nachricht in ein anderes Thema verschoben wird, kann sich der Zähler ändern. Das Verschieben löst keinen Hinweis aus. Eine neue Nachricht kann dich auch dann benachrichtigen, wenn gleichzeitig eine ältere zurückgerufen wird.

Unter deinen Initialen aktivierst du **Benachrichtigungen im Hintergrund**. Android prüft das gewählte Profil regelmäßig. Je nach Installation kannst du unter **Zustellung** UnifiedPush oder Firebase auswählen. Der Dienst erhält dann eine Geräteadresse. Die Zustellung kann sich verzögern.

**Ruhezeit** gilt für ein ganzes Profil. Starte sie für 1, 4 oder 12 Stunden, bis zum Ausschalten oder jede Woche zu bis zu acht Zeiten. Sie geht allen Chats, Themen und temporären Hinweisen vor. Nachrichten kommen weiter an. Ist danach noch etwas ungelesen, folgt ein Hinweis. Android kann ihn im Ruhezustand verzögern. Bei geschlossenem Browser-Tab kommt er erst mit der nächsten Nachricht. Safari zeigt stattdessen während der Ruhe einen Hinweis ohne Ton und danach keinen weiteren.

Unter Android bleiben verborgene Chats standardmäßig stumm. Öffne sie mit der echten PIN und wähle in den Details **Temporäre Hinweise für dieses Thema** oder **Temporäre Hinweise für diesen Chat**. Wähle 1, 4, 12 oder 24 Stunden. Stummgeschaltete sichtbare Themen bieten dieselbe Ausnahme. Ein Hinweis zeigt weder Namen noch Inhalt und erhöht keinen Zähler. Er kann in der Systemchronik sichtbar bleiben.

**Temporäre Hinweise beenden** ist immer im Menü und auf dem Sperrbildschirm der App verfügbar. Halte alternativ das App-Symbol gedrückt und wähle **Timer beenden**. Du brauchst keine PIN. Eine alternative PIN oder ein Neustart beendet ebenfalls alle Android-Timer auf diesem Gerät. Reguläre Hinweise bleiben aktiv.

Im Browser sind Timer auf den geöffneten Tab beschränkt. Web Push für geschlossene Tabs ist optional. Apple unterstützt Timer für stummgeschaltete Themen im laufenden Prozess. Öffne im Browser **Details → Unterhaltung verbergen** oder in einem benannten Thema **Thema verbergen**. Lege eine separate PIN mit 6–12 Ziffern fest. Sie lässt sich nicht zurücksetzen.

Öffne **Einstellungen → Verborgene Chats** mit dieser PIN. Unter **Alternative PIN festlegen** kannst du weitere PINs einrichten. Jede öffnet eine leere Ansicht und beendet temporäre Hinweise. Nach fünf Fehlversuchen musst du 30 Sekunden warten. Mit **Fertig** oder beim Wechsel des Tabs schließt sich die verborgene Ansicht. Wähle dort unter **Details** die Option **Im Posteingang anzeigen** oder **Thema wieder anzeigen**. Einzeln verborgene Themen bleiben beim Einblenden der Unterhaltung verborgen. Jedes Profil behält seine eigenen PINs und Nachrichten.

Auf dem iPhone, iPad und Mac schützt die App-Sperre die gesamte App. Die verbundene Apple-App bietet kein verborgenes Postfach und keine alternativen PINs. Das Verbergen unter Android oder im Browser wirkt nur auf diesem Gerät.

## Postfach auf dem iPhone

Tippe auf den Namen, um den letzten Entwurf fortzusetzen. Die Zahl öffnet stattdessen ungelesene Nachrichten. Klappe die Themen auf, um eines direkt auszuwählen. Mit der Suche im Thema kannst du eine Nachricht im Zusammenhang lesen und an deine Stelle zurückkehren. Wenn du das Thema für dich leerst, verschwinden Nachrichten und Entwurf aus deiner Ansicht. Das verschlüsselte Protokoll kann die ursprünglichen Nachrichten behalten.

**Zustellung pausieren** im Dienstmenü stoppt neue Anfragen des Profils. Du kannst weiterhin lesen und Entwürfe bearbeiten. Laufende Anfragen und Push-Registrierungen bleiben bestehen. **Zustellung fortsetzen** versucht wartende Nachrichten erneut zu senden.

**Erneut mit diesem Profil verbinden** erstellt in den Kontaktdetails einen Einmalcode für einen separaten Chat beim selben Dienst. Vergleicht unter **Ausstehend** alle acht Gruppen des neuen Sicherheitscodes. Bei einem anderen Profilschlüssel ist die Bestätigung gesperrt. Verlauf, Entwürfe und wartende Nachrichten bleiben im alten Chat.

Unter **Navigationsbericht** kannst du auf beiden Mobilgeräten die letzten 64 Schritte im Arbeitsspeicher aufzeichnen. Stelle den Fehler nach und prüfe die Vorschau, bevor du den Bericht teilst. Ausschalten, Sperren oder Profilwechsel löscht die Schritte.

## Unterbrochene Anfragen und neue Einladungen

Ein Code verschwindet nach 15 Minuten. Hat die andere Person ihn rechtzeitig eingelöst, könnt ihr den Sicherheitscode später vergleichen. Setze einen pausierten Dienst dafür fort.

Ändert jemand die Einstellungen zur Kontaktaufnahme, suche den Nutzernamen erneut und prüfe die Auswahl vor dem Senden. Bei unklarer Zustellung öffne die Anfragen erneut und wähle **Gespeicherte Antwort erneut senden**. **Anfrage fertig entfernen** schließt einen bereits erfolgreichen Versand ab.

Nach dem Ausschluss aus einer Gruppe kannst du eine neue Einladung annehmen. Dein bisheriger Verlauf bleibt erhalten, wenn du ihn behalten hast. Nachrichten aus der Zeit deiner Abwesenheit erhältst du nicht. Beide Seiten sollten vorher die App aktualisieren.

## Per QR-Code oder Link einladen

Jede Einladung hat einen QR-Code, einen HTTPS-Link und einen Code zum Eintippen. Daneben steht, welchen Profilnamen die andere Person sieht. Erst wenn beide den Sicherheitscode verglichen und bestätigt haben, könnt ihr schreiben.

**Mehrere Personen einladen.** Wähle **Mehrfach nutzbare Einladungen → Einladung erstellen**. Lege Bezeichnung, Anzahl der Nutzungen und Ablauf zwischen 15 Minuten und 30 Tagen fest. Jede Person wird eine eigene Anfrage. Die Bezeichnung bleibt auf deinem Gerät. In der Liste kannst du Einladungen widerrufen. Bisherige Anfragen und Chats bleiben. Wer den Code hat, kann ihn nutzen oder weitergeben. Teile ihn deshalb privat.

**Eine Einladung annehmen.** Öffne den Link, scanne den QR-Code oder gib den Code ein. Prüfe Dienst und Profil und wähle dann **Kontakt anfragen** oder **Anfrage senden**. Öffnen und Scannen verbrauchen die Einladung nicht. Ohne Profil richtest du zuerst eines ein. Die Einladung wartet so lange. Sie ist kein Zugangscode für den Dienst. Gehört sie zu einem anderen Dienst, wechselt Sprigs nicht von selbst.

## Mehrere Profile

In der **Profilübersicht** kannst du die lokalen Zähler für ungelesene Nachrichten und ausstehende Aktionen für jedes Profil einzeln einschalten. Öffne das Profil, um neue Nachrichten abzurufen. Prüfe vor dem Teilen in der Vorschau, welchen Namen und welches Foto die andere Person sieht.

Jedes Profil hat eigenen Namen, Schlüssel, Kontakte, Notizen, Dienste und Hinweise. Kontakte sehen keinen Zusammenhang. Möglich sind bis zu acht. Wähle im Browser deinen Namen unter dem Postfach, auf Android deine Initialen → **Profile** und auf Apple-Geräten das Profilmenü → **Profile**. Ein Dienst kann dennoch bemerken, dass Profile dasselbe Gerät oder Netz nutzen. Mit Push von Apple oder Firebase teilen sie sich eine Zustelladresse.

**Profile unterscheiden.** Wähle in **Profile** auf einer Karte **Aussehen**. Lege eine private Bezeichnung, eine Farbe und ein Symbol oder Foto fest. Nur dieses Gerät speichert sie. Kontakte sehen weiterhin den Namen des Profils. Auf Android zeigt ein Profil mit Gerätesperre davon nichts, bis es offen ist. Die Karte zeigt auch Hinweise, aktive Einladungen und die Ruhezeit dieses Profils. Bei einem geschlossenen Profil ist die Zahl der Einladungen eine Obergrenze. Nach einem Update kann im Browser etwas unbekannt sein, bis du das Profil einmal öffnest. Im Chat steht immer ganz, als welches Profil du schreibst.

**Einen einzelnen Code zeigen.** Wähle auf der Karte **QR zeigen**. Ein anderes Profil öffnet sich dafür zuerst. Erst deine Auswahl erstellt eine Einladung. Der Bildschirm zeigt dann nur den Code, den Namen, den die andere Person sieht, und die Grenzen der Einladung. Sobald der Code benutzt oder abgelaufen ist, verschwindet er.

**Profil entfernen** widerruft zuerst offene Einladungen. Bestätigt der Dienst das nicht, wird nichts gelöscht. Danach werden Schlüssel, Chats und Notizen auf diesem Gerät gelöscht. Öffnest du auf Apple-Geräten währenddessen einen Hinweis eines anderen Profils, bricht das Entfernen ab. Bereits widerrufene Einladungen bleiben widerrufen.

Eine unberührte Einrichtung wird beim nächsten neuen Profil wieder angeboten. Enthält sie eine Einladung oder einen Schlüssel, bleibt sie, bis du sie öffnest und **Diese Einrichtung verwerfen** wählst.

## Ausstehendes und Kontaktdetails

**Ausstehend** oben im Postfach sammelt alles, was noch kein Chat ist. Die Zahl zählt nur, was dich braucht: Einladungen zum Prüfen, Codes zum Vergleichen, Gruppeneinladungen und Nachrichtenanfragen. Darunter stehen die ersten Namen. In der Liste findest du auch wartende Personen sowie aktive und beendete Einladungen. Das Postfach wiederholt sie nicht. Die Suche und der Gruppenfilter finden sie weiterhin. Die Liste gehört zum offenen Profil. Ein verborgenes Postfach zeigt keine.

Ein abgelaufener Code verschwindet, sobald der Dienst bestätigt, dass ihn niemand rechtzeitig genutzt hat. Im Browser entfernst du ihn selbst, nach derselben Prüfung.

In den **Kontaktdetails** siehst du, wie und wann der Kontakt entstand, wann du den Sicherheitscode angenommen hast und den Code selbst. Ein Spitzname hilft bei gleichen Namen. Nur dieses Profil sieht ihn. Die Suche findet Personen über Spitznamen, eigenen Namen, Notiz oder die Bezeichnung deiner Einladung. Zuerst steht, was nur du siehst, dann, was du mit dem Chat tun kannst. Löschen, Blockieren und Entfernen stehen zuletzt in einem eigenen Teil.

## Name und Foto ändern

Öffne **Dein Name und Foto** in den Einstellungen eines Profils. Beim Speichern erfährt niemand davon. Wähle **An Kontakte senden** und dann jede Person einzeln. Sie sieht den Vorschlag unter **Ausstehend** und entscheidet selbst. Sprigs meldet dir nicht, wie. Du siehst nur, ob er gesendet wurde.

Neue Kontakte sehen deinen aktuellen Namen, ebenso jemand, mit dem du die Verbindung erneuerst. Alle anderen behalten den bekannten Namen, auch in Nachrichten und bestehenden Gruppen. Die Zeile **als …** über einem Chat zeigt den Namen, den deine Nachrichten dort tragen. Beim Erstellen einer Gruppe steht dort, welchen Namen die Mitglieder sehen. Gesendetes lässt sich nicht zurückholen. Mit älteren Apps bleibt der frühere Name sichtbar.

Ändert ein Kontakt seinen Namen, vergleiche ihn mit dem alten. Sprigs warnt bei einem schon vergebenen Namen. Ähnlich aussehende Buchstaben erkennt es nicht. Der Sicherheitscode bleibt gleich. Name und Foto beweisen nie, wer jemand ist.

**Unter Android erreichte ein neuer Name früher sofort alle Kontakte.** Jetzt wählst du selbst aus.

## Privatsphäre und Speicher

Die Seite zeigt, was Kontakte und Dienst sehen, was auf dem Gerät bleibt und welche Chats am meisten Platz brauchen. Dort löschst du die Nachrichten und Entwürfe eines Chats auf diesem Gerät. Andere behalten ihre. Trifft währenddessen eine Nachricht ein, wird nichts gelöscht. Unter Android werden verborgene Chats weder gezählt noch erwähnt.

## Private Notizen

Öffne die Details eines Kontakts und wähle **Private Notiz hinzufügen**. Nur dieses Profil auf diesem Gerät kann sie lesen. Sie wird nie gesendet. Auf Android schützt die PIN auch die Notizen verborgener Kontakte.

## Sprachnachrichten

Solange das Eingabefeld leer ist, nimmt der Knopf daneben auf. Tippe einmal und sprich, ohne ihn zu halten. Tippe auf **Stopp**, höre dir die Aufnahme an und sende oder verwirf sie. Nach zwei Minuten ist Schluss. Verlässt du den Chat, geht das Mikrofon aus und das Gesagte wartet dort auf dich. Eine Sperre oder ein anderes Profil verwirft es.

**Senden** speichert einen Text zuerst auf diesem Gerät. Danach geht er genau einmal hinaus, auch wenn der Dienst gerade fehlte oder du die App geschlossen hast. Lehnt dein Gerät das Speichern ab, wurde nichts gesendet. Der Text bleibt im Feld.

**Fotos, Dateien und Aufnahmen brauchen den Dienst in diesem Moment.** Zuerst wird der Inhalt hochgeladen, erst dann wird die Nachricht gespeichert. Ohne Verbindung wird nichts gesendet, und nichts wartet im Hintergrund. Sprigs sagt dir das. Eine Aufnahme bleibt für einen neuen Versuch offen. Sie ist nicht gespeichert und verschwindet beim Schließen der App. Wähle ein Foto oder eine Datei erneut aus, falls sie nicht mehr angezeigt wird.

In Zweierchats und Gruppen kannst du mehrere Texte ohne Verbindung senden. Sie warten auf deinem Gerät, bis wieder eine Verbindung besteht. Im Browser und auf Apple-Geräten gehen wartende Texte nur hinaus, solange die Seite oder App offen ist. Die Browserseite selbst lässt sich ohne ihren Dienst nicht öffnen.

Ziehe über die Balken, um an eine Stelle zu springen. **1×** wechselt zu anderthalbfachem und doppeltem Tempo.

**Auf diesem Gerät verschriftlichen** macht aus Sprache Text, ohne etwas zu versenden. Es erscheint nur, wenn das System das offline in einer deiner Sprachen kann: auf den meisten neueren Apple-Geräten und in manchen Versionen von Chrome, dort in Echtzeit. Apple fragt erst nach Zugriff auf die Spracherkennung. Unter Android gibt es das nicht, weil die Spracherkennung dort stattdessen das Mikrofon öffnen kann. Der Text kann falsch sein. Nur du siehst ihn, und die Suche findet ihn.

**Auf diesem Gerät behalten** im Menü einer Nachricht speichert sie hier. So bleibt sie abspielbar, wenn der Dienst seine Datei löscht, normalerweise nach sieben Tagen.

**Sprachnachrichten von diesem Gerät entfernen** unter **Privatsphäre und Speicher** ist aus. Schaltest du es ein, verschwinden gelesene Nachrichten nach 7, 30 oder 90 Tagen. Vorher siehst du, wie viele sofort gehen. Behaltene und ungelesene bleiben. Das lässt sich nicht rückgängig machen.

Manche Browser nehmen in einem Format auf, das iPhone, iPad und Mac nicht abspielen. Speichere die Datei dort und öffne sie in einer anderen App.

## Medien und Gerätewechsel

Unter **Fotodownloads** wählst du **Automatisch**, **Nur WLAN** oder **Manuell** für alle Profile auf dem Gerät. Die Einstellung gilt für neue automatische Downloads. Ein Tipp kann mobile Daten verbrauchen. Tippe auf die Vorschau, um sie zu vergrößern.

Wenn **Automatisch** ausgewählt ist und Sprigs auf dem iPhone oder auf Android geöffnet und entsperrt ist, lädt die App unterstützte Fotos automatisch und zeigt eine Vorschau im Chat. Sprigs lädt bis zu vier ungelesene Fotos im Voraus. Weitere Bilder lädt die App beim Scrollen. Das verbraucht unterwegs mobile Daten und zählt zum Downloadlimit des Dienstes. In verborgenen Android-Chats lädst du Fotos weiterhin von Hand.

Wenn der Download fehlschlägt, stelle die Verbindung wieder her und versuche es erneut. Zuletzt geladene Fotos sind eventuell auch offline sichtbar, bis die App den Speicher freigibt oder beendet wird. Um eine Kopie zu behalten, tippe auf dem iPhone auf den Dateinamen oder wähle auf Android im Nachrichtenmenü die Option zum Speichern. Sprigs legt keine Fotos automatisch in deiner Galerie ab.

Tippe neben dem Eingabefeld auf **+**. Wähle eine Datei, ein Bild oder Video oder nimm ein kleines Kamerabild auf. Dateien dürfen bis zu 8 MiB groß sein. Downloads laufen normalerweise nach sieben Tagen ab.

Unter Android erhältst du über **Gerät wechseln** eine verschlüsselte Datei und einmalig einen Schlüssel. Bewahre beides getrennt auf. Die Datei enthält private Schlüssel und verborgene Chats. Verwende dafür deine echte PIN. Wähle auf dem neuen Gerät **Gerät wiederherstellen**. Verwende danach das alte Profil nicht mehr. Die Gerätesperre muss erneut aktiviert werden.

## Private und berufliche Dienste

Unter deinen Initialen → **Nachrichtendienste** kannst du eine HTTPS-Adresse hinzufügen. Ein Dienst kann eine Einladung, manuelle Freigabe, E-Mail oder Anmeldung beim Identitätsanbieter verlangen. Teile bei der manuellen Freigabe den vollständigen Anfragecode wie oben beschrieben. Gib den Bestätigungscode aus dem Browser nur in der ursprünglichen App ein. Ein Dienstzugang erlaubt noch keine Direktnachrichten.

Wähle einen Standarddienst für neue Verbindungen. Bestehende Gespräche bleiben beim gewählten Dienst. Für eine getrennte Identität erstellst du ein [weiteres Profil](#mehrere-profile). Über **Zu einem Relay einladen** sendest du einem bestätigten Kontakt eine an dessen Profilschlüssel gebundene Einladung.

## Verbundener Browser

Öffne den Pfad `/ui/` auf dem Testserver. Im Browser entsteht ein eigenes Profil mit eigenen Schlüsseln. Das Löschen der Websitedaten kann den Verlauf unwiederbringlich löschen.

Verbinde den eigenen Browser und Android wie zwei Kontakte. Prüfe beide Sicherheitscodes. Wähle im Browser beim Telefon **Details → Mit meinem Android-Telefon verknüpfen**. Öffne auf Android die Kontaktdetails des Browsers. Wähle **Browser mit Thema verknüpfen** und gib innerhalb von fünf Minuten den Code ein. Erlaube den Zugriff für genau ein sichtbares Thema. Für 24 Stunden kann der Browser neue Texte lesen und in deinem Namen antworten. Frühere Nachrichten, Dateien und Gruppen werden nicht übertragen. Ausblenden oder Trennen stoppt die Weitergabe. Zugestellte Kopien bleiben erhalten.

Nur Testdaten verwenden. Das Verschlüsselungsverfahren ist experimentell und wurde nicht unabhängig geprüft.

## Browser-Demo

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

Die separaten Android- und Apple-Testansichten verwenden das Testpostfach von Alex. Nur im Browser kannst du die Person wechseln. Beim Beenden des App-Prozesses gehen alle Änderungen verloren.

1. Wähle **Privat** oder **Arbeit**. Klappe die Themen mit dem Pfeil auf oder suche nach **August picks**.
2. Beginne in **Drinks next week** einen Entwurf. Wähle unter Android **Neues Thema** oder auf Apple-Geräten das Stiftsymbol. Prüfe den Empfänger. Gib einen Namen und eine erste Nachricht ein und tippe auf **Senden**. In einer Gruppe sehen alle Mitglieder das Thema.
3. Mit der Glocke schaltest du das Gespräch stumm. Der Name führt zum letzten Entwurf, die Zahl daneben zur neuesten ungelesenen Nachricht.

## Verbundene App 0.3.6

Verwende nur erfundene Daten. Unter Android und im Browser kannst du in den Details ein Thema für dich umbenennen, archivieren oder seinen lokalen Verlauf löschen. Eine neue Nachricht holt das Thema aus dem Archiv. Unter Android schützt die echte PIN jetzt auch den gespeicherten verborgenen Verlauf. Öffne diesen nach dem Update einmal mit der echten PIN. Metadaten und noch nicht gesendete Nachrichten können im äußeren Gerätespeicher verbleiben. Es gibt keine Garantie gegen eine Untersuchung des Geräts.

Ist ein Dienst ausgefallen, pausiere ihn. Für geeignete direkte Kontakte wählen beide Android-Nutzer denselben neuen Dienst und in den Kontaktdetails **Sicher neu verbinden**. Einer erstellt einen Code, der andere gibt ihn ein. Vergleicht alle acht Gruppen des Sicherheitscodes und bestätigt beide. Offene Sendungen, aktive Gruppenverbindungen oder Browserfreigaben verhindern den Wechsel.

Im Browser bietet **+** Fotos und Dateien mit Vorschau. Hinweise und Zähler lassen sich in den Einstellungen einschalten. Der Tab muss geöffnet bleiben. Exportiere dein Browserprofil verschlüsselt und bewahre den Code getrennt auf. Schließe das alte Profil vor der Wiederherstellung auf derselben Website. Benutze nie beide Kopien gleichzeitig.
