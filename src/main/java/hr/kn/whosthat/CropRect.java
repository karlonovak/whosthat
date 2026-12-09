package hr.kn.whosthat;

/** A rectangle to black out, given by two corners (not necessarily ordered). */
public record CropRect(int x1, int y1, int x2, int y2) {
}
