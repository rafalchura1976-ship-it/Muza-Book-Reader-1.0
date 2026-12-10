# Muza Book Reader 1.0
Pierwszy prototyp Android 8+ (Java, natywne Android API). Bez reklam, bez uprawnienia INTERNET w samej aplikacji. Silnik TTS może korzystać z sieci niezależnie.

## GitHub – kompilacja
1. Utwórz repozytorium i rozpakuj ZIP. Wgraj zawartość katalogu projektu do głównego katalogu repozytorium (także ukryty `.github/workflows/build.yml`). Nie wgrywaj jedynie ZIP-a.
2. Actions → Buduj APK → Run workflow (lub push na main/master).
3. Po zielonym wyniku pobierz artefakt `Muza_Book_Reader_1.0_APK`, rozpakuj i zainstaluj `app-debug.apk`. Android może wymagać zezwolenia na instalację z danego źródła.
4. APK debug z kolejnych niezależnych kompilacji może wymagać odinstalowania wcześniejszej wersji (utrata ustawień), jeśli podpis debug się zmieni. Docelowo warto użyć stałego klucza.

## Funkcje
- PDF z tekstem, EPUB bez DRM, TXT, DOCX, HTML, FB2. W PDF odczyt kolejności kolumn zależy od układu dokumentu. OCR, RTF, MOBI i zapis MP3 nie są jeszcze obsługiwane.
- Głośność multimediów na ekranie głównym (zmienia również głośność innych aplikacji korzystających z tego strumienia), szybkość 0,25–3x, wysokość głosu, dodatkowe przerwy po przecinku, kropce i akapicie.
- Keep Alive: cichy sygnał 180 Hz, 0,1–5% amplitudy, domyślnie 0,5%. Zacznij od niskiej wartości. Nie gwarantuje utrzymania połączenia radiowego; zapobiega uśpieniu toru audio w niektórych urządzeniach. Może zwiększać zużycie baterii.
- Czytanie w usłudze foreground, powiadomienie i MediaSession, timer, zapamiętywanie ostatniego pliku i miejsca (od początku bieżącego fragmentu), wybór głosu dostępnego w systemowym silniku TTS. Przerwy są dodawane do naturalnych przerw lektora, a rozdzielanie przy przecinkach może wpływać na intonację.
- Po zmianie systemowego silnika TTS zakończ aplikację przyciskiem Zakończ i uruchom ponownie.

## Test pierwszej wersji
Otwórz TXT, potem PDF i EPUB. Sprawdź zmianę głośności, tempo, przerwy, pauzę, wygaszony ekran, Bluetooth i ponowne otwarcie książki. Porównaj czytanie z Keep Alive włączonym i wyłączonym. Ustaw timer i wygasz ekran. W razie problemów sprawdź ustawienia baterii Androida. Projekt nie był kompilowany ani uruchamiany w środowisku autora (brak Android SDK/Gradle); wynik pierwszej kompilacji GitHub i test telefonu są wymagane.
