package com.ubnori.university.dto;

import com.ubnori.university.Mascot;

public record MascotResponse(String name, String imageUrl, String pieceSpriteUrl) {

    public static MascotResponse from(Mascot mascot) {
        return new MascotResponse(
                mascot.getName(), mascot.getImageUrl(), mascot.getPieceSpriteUrl());
    }
}
