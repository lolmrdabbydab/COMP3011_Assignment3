/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

/**
 * One slice of the media's audio, ready to upload for transcription.
 *
 * <p>The uploaded audio covers {@code [audioStartUs, audioStartUs + duration)}: the window's core plus a short overlap
 * on each side, so words cut at an edge are heard whole by the neighbouring window. Only words whose midpoint lies in
 * the core {@code [coreStartUs, coreEndUs)} are kept, so neighbouring windows never show the same word twice.
 * Immutable apart from the WAV array, which is never modified after construction.
 *
 * @param index        position of the window in the media, from 0
 * @param coreStartUs  media time where this window's words begin
 * @param coreEndUs    media time where the next window's words begin
 * @param audioStartUs media time of the first uploaded sample
 * @param wav          complete 16 kHz mono WAV file
 */
public record AudioWindow(int index, long coreStartUs, long coreEndUs, long audioStartUs, byte[] wav) {
}
