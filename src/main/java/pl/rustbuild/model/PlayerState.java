package pl.rustbuild.model;

import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;

import org.bukkit.Location;
import org.bukkit.entity.BlockDisplay;

import java.util.ArrayList;
import java.util.List;

public final class PlayerState {

    public PieceType piece =
            PieceType.FOUNDATION;

    /*
     * Podstawowy poziom budowania:
     * SLOMA / TWIG.
     */
    public Tier tier =
            Tier.TWIG;

    /** 0..3 (x90 stopni) */
    public int rot = 0;

    /**
     * Pozycje, w ktorych gracz aktualnie
     * widzi falszywe bloki preview.
     */
    public final List<Location> ghost =
            new ArrayList<Location>();

    /**
     * Wizualne preview jest teraz robione przez BlockDisplay zamiast
     * client-side fake blokow. Dzięki temu nie da sie "kopac" szkła
     * i klient nie odtwarza dzwieku tluczonego szkła przy LPM.
     */
    public final List<BlockDisplay> ghostDisplays =
            new ArrayList<BlockDisplay>();

    public String lastSig = "";

    public int age = 0;

    /** Czy actionbar HUD planu jest aktualnie wyswietlany. */
    public boolean buildHudVisible = false;

    /** Ostatni tick/moment, gdy placer mial poprawny target preview. */
    public long lastGhostTargetAt;

    public long nextPlaceAt;
    public long nextMessageAt;
}