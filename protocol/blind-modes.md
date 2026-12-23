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

## Blitz, Pixel and Survival

Use updated clients throughout a session. The optional `config.challenge`
string defaults to empty for earlier games. The host resolves all answers
and deadlines. Desktop and iPhone also use this state machine with one
member for solo challenges.

- `blitz` gives the group 30,000 ms of guessing time. Each guess phase
  lasts at most 5,000 ms and ends early when everyone answers. The host
  adds the time spent guessing to `blitzUsedMs` at reveal. Countdown,
  reveal and failed clips do not consume the budget. A short playlist
  cycles, with a ceiling of 50 rounds.
- `pixel` uses four different album names and requires distinct artwork.
  During guessing, the UI receives the cover without the album name
  on desktop and iPhone. Render it at 6, 12, 24, 48 and 96 pixels per
  side over five equal intervals. Reveal the album after voting.
- `survival` enables progressive timing (two seconds shorter per round,
  minimum three seconds). Three false entries in a player's score history
  put them in spectator mode. Spectators cannot answer and do not hold
  up a round. A timeout counts as a miss. The game ends after the last
  scheduled round or when no connected player has lives left.
