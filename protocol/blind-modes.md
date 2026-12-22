# Lyrics and impostor rounds

Use updated Android, desktop and iPhone clients throughout the session.
Older clients may show a title question when they receive a new round.

## Lyrics

The host fetches lyrics from its existing providers before starting the game.
A round carries an optional `prompt` string with a missing final word and four
distinct `choices`. The usual `correct` index is hidden until reveal.
The host sends only the question and choices. It skips songs without enough
usable lines. For timed lines playback starts up to 1.5 seconds before the line.

## Impostor

Start with at least three listeners using headphones and at least two distinct
songs in the rounds. The host sets `config.impostor` to true. At the start of
each round it picks one current member, including the host, at random. The
choices list names in join order, prefixed with their position. Each player
describes their clip and votes for the player they think hears a different song.
Correct votes earn the usual time-based points.

The host keeps the assigned member ID locally. It selects a different track
from the other rounds and sends a separate playback anchor to each peer in
both welcome and state messages. During guessing the current round track
matches that peer's anchor and the correct index is -1. During reveal all
players see the majority track and the correct player. The game ends after
the round if fewer than three players remain.
