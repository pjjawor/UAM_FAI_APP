# UAM FAI — Fixed Asset Inventory

Aplikacja Android do inwentaryzacji środków trwałych: skanowanie kodów, karta przedmiotu,
oznaczanie do zmiany miejsca użytkowania i do likwidacji, realne miejsce przedmiotu.

Dane są w prywatnym arkuszu Google właściciela; aplikacja łączy się z nim przez skrypt arkusza
(adres i klucz wpisuje się w ustawieniach aplikacji — nie ma ich w tym repozytorium).
**W tym repozytorium nie ma żadnych danych ani skryptów** — tylko kod aplikacji. Testy używają danych zmyślonych.

## Funkcje
- Wyszukiwarka pod kciukiem (dół ekranu) w 4 trybach: **Numer** (PN lub stary numer), **Nazwa**, **Osoba**, **Miejsce**;
  skaner kodów w pasku wyszukiwania (skaner Google, bez uprawnienia do aparatu).
- Jedno trafienie → od razu karta przedmiotu; ten sam numer przy kilku pozycjach → ostrzeżenie.
- Karta: dane z wykazu (szare, edycja tylko z potwierdzeniem), realne miejsce, „sprawdzono” (inwentaryzacja),
  status: w użyciu / do zmiany miejsca (do kogo → przekazano) / do likwidacji → nr wniosku → zlikwidowano, notatki.
- Listy: do likwidacji, w likwidacji, do zmiany miejsca, zlikwidowane, sprawdzone dziś; skala listy 25–150 %.
- **Profil osoby** (pokój, dyżury, telefon, e-mail, sprzęt na stanie według statusu, sprzęt przekazywany do niej, rewersy).
  Każde nazwisko w aplikacji prowadzi do tego samego profilu, każdy numer do tej samej karty przedmiotu.
- **Rewersy**: lista (aktywne / po terminie / zwrócone), karta rewersu z PDF, oznaczanie zwrotu,
  wystawianie nowego rewersu z karty przedmiotu, profilu osoby albo listy (numer i PDF nadaje arkusz).
- Działa bez sieci: baza w pamięci telefonu, zmiany w kolejce wysyłane, gdy jest internet (każda dokładnie raz).

## Budowanie
GitHub Actions buduje APK przy każdym wypchnięciu na `main` i publikuje go jako wydanie „latest”.
Stały klucz podpisu: sekret repozytorium `DEBUG_KEYSTORE_B64` (base64 pliku keystore).
