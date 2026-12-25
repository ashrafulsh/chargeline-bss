package dev.chargeline.rating;

public sealed interface RatingResult permits Rated, NoPrice {}
