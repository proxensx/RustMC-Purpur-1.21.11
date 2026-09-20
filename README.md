# RustMC 2.0.2 — Purpur 1.21.11

Port pluginu RustMC ze Spigot 1.8.8 na API Paper/Purpur 1.21.11.

## Wymagania

- Java 21
- Maven 3.9+
- Purpur 1.21.11

## Budowanie

Windows: uruchom `build.bat` albo wpisz:

```bat
mvn clean package
```

Gotowy plugin powstanie jako:

```text
target/RustMC-Purpur-1.21.11.jar
```

## Import do IntelliJ IDEA

Nie tworz nowego projektu przez `Maven Archetype`.

1. Rozpakuj caly ZIP ze zrodlem do zwyklego folderu.
2. W IntelliJ wybierz `File -> Open` (na ekranie startowym samo `Open`).
3. Wskaz folder `RustMC-Purpur-1.21.11`, w ktorym bezposrednio znajduje sie `pom.xml`.
4. Wybierz `Open as Project` / `Trust Project`.
5. Ustaw JDK 21: `File -> Project Structure -> Project SDK -> Java 21`.
6. Poczekaj, az Maven pobierze zaleznosci i zakonczy indeksowanie.

Kompilacja w IDEA: otworz panel Maven po prawej i uruchom
`Lifecycle -> package`. Gotowy JAR znajdziesz w katalogu `target`.

## Najwazniejsze zmiany portu

- stare `Material + byte data` zostalo przeniesione na wspolczesne `BlockData`;
- zachowano kierunki schodow, gorne/dolne slaby, osie pni i dwuczesciowe drzwi;
- actionbar, chat, tablista i kolorowe wiadomosci uzywaja Adventure/MiniMessage;
- usunieto refleksje NMS oraz wstrzykiwanie handlera Netty;
- Plan Budowy, Mlotek, Szafa i Schematy maja bezpieczne identyfikatory PDC;
- stare wpisy konstrukcji z nazwami materialow 1.8 sa mapowane podczas ladowania;
- rozpoznawanie pni i lisci korzysta z tagow 1.21, wiec obsluguje wszystkie typy drewna;
- projekt ma poprawny uklad Maven i kompiluje sie na Java 21.

## Poprawki 2.0.2

- menu Szafy zachowuje kontekst po kazdym odswiezeniu;
- autoryzowanie, usuwanie pojedynczych graczy i czyszczenie listy dziala po UUID;
- drzwi w `DOORWAY` obsluguja tylko glowna reke, wiec nie przelaczaja sie dwa razy;
- zelazne drzwi konstrukcji sa otwierane przez plugin i respektuja autoryzacje Szafy.

## MiniMessage

Format czatu w `config.yml` obsluguje MiniMessage, np. gradient:

```yaml
chat:
  player-format: "<dark_gray>[<gray>GRACZ</gray>]</dark_gray> <gradient:#22d3ee:#60a5fa><name></gradient><dark_gray>: </dark_gray><white><message>"
```

Stare formaty z kodami `&` nadal sa obslugiwane.

## Aktualizacja serwera

1. Zrob kopie katalogu `plugins/RustBuild` / `plugins/RustMC` i swiata.
2. Usun stary plik JAR pluginu z 1.8.8.
3. Wloz `RustMC-Purpur-1.21.11.jar` do katalogu `plugins`.
4. Uruchom serwer na Java 21 i sprawdz konsole.

Nie uruchamiaj rownoczesnie starego i nowego JAR-a.
