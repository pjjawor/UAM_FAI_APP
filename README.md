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
- **Wypożyczenia studentom** (Listy → Inne listy, albo ⋮ na karcie przedmiotu): umowa użyczenia wypełniana danymi
  sprzętu z bazy i danymi studenta; dokument i PDF tworzy arkusz z szablonu (skrypt v6). PESEL i adres trafiają tylko
  do arkusza — telefon ich nie zapisuje. Lista aktywne / po terminie / zwrócone, karta umowy z PDF, oznaczanie zwrotu.
  Od skryptu v8: na karcie przedmiotu (po zeskanowaniu) sekcja „Wypożyczenia” z „Wystaw rewers” i „Wypożycz studentowi”;
  można od razu wpisać dane w telefonie albo tylko oznaczyć sprzęt do wypożyczenia i uzupełnić dane w arkuszu
  (wiersz „DO UZUPEŁNIENIA” w zakładce „Wypożyczenia”, potem FAI → Umowa użyczenia: utwórz). Oznaczać można też w arkuszu,
  wpisując numer środka w nowym wierszu tej zakładki.
- **Sprzęt własny** (skrypt v7): własna ewidencja drobnego sprzętu spoza wykazu (przejściówki, kable, część laptopów),
  osobno od Bazy. Własne numery (przedrostek z Ustawień arkusza, np. „WPiK-1”), etykiety z kodem QR albo kreskowym
  (PDF A4, naklejki 3 × 8, 70 × 37 mm). Skan etykiety otwiera kartę: „Wydaj pracownikowi” / „Oddane — przyjmij zwrot”,
  historia wydań, sprzęt własny w profilu osoby. Działa też bez internetu (zmiany czekają w kolejce).
- **Aktualizacje z aplikacji**: przy starcie (co najwyżej raz na 6 h) aplikacja sprawdza wydanie „latest”;
  gdy jest nowsza wersja, pokazuje komunikat, pobiera APK (z kontrolą SHA-256) i otwiera instalator Androida.
  Za pierwszym razem Android prosi o zgodę „Zezwalaj z tego źródła”. Ręcznie: Ustawienia → Sprawdź aktualizacje.
- Działa bez sieci: baza w pamięci telefonu, zmiany w kolejce wysyłane, gdy jest internet (każda dokładnie raz).

## Budowanie
GitHub Actions buduje APK przy każdym wypchnięciu na `main` i publikuje go jako wydanie „latest”
razem z `version.json` (versionCode = numer przebiegu CI, rozmiar i SHA-256 APK) — z niego aplikacja wie o aktualizacji.
Stały klucz podpisu: sekret repozytorium `DEBUG_KEYSTORE_B64` (base64 pliku keystore).
