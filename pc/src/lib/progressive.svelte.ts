import { tick } from "svelte";

/** Lignes affichées d'abord, puis ajoutées à chaque fois qu'on approche du bas. */
const FIRST = 120;
const STEP = 200;

/**
 * Affichage progressif d'une longue liste : seul son début est dans la page, la suite arrive quand on défile vers
 * le bas. Une liste de milliers de titres ne crée plus des milliers de lignes d'un coup (ni ne les met à jour à
 * chaque changement). Tous les éléments affichés sont toujours un début de liste continu.
 */
export class Progressive {
  limit = $state(FIRST);

  /** Repart du début (nouvelle liste, nouvelle recherche). */
  reset() {
    this.limit = FIRST;
  }

  /** Tout afficher (par exemple avant de tout sélectionner). */
  showAll() {
    this.limit = Infinity;
  }

  /** À poser sur un élément placé après la liste : quand il approche de l'écran, la suite est ajoutée. */
  sentinel = (node: HTMLElement) => {
    const root = scrollParent(node);
    const io = new IntersectionObserver(
      async (entries) => {
        if (!entries.some((e) => e.isIntersecting)) return;
        this.limit += STEP;
        await tick();
        // Toujours près du bas (grand écran) : une nouvelle mesure relance l'ajout si besoin.
        io.unobserve(node);
        io.observe(node);
      },
      { root, rootMargin: "1200px 0px" },
    );
    io.observe(node);
    return { destroy: () => io.disconnect() };
  };
}

function scrollParent(node: HTMLElement): HTMLElement | null {
  for (let el = node.parentElement; el; el = el.parentElement) {
    const o = getComputedStyle(el).overflowY;
    if (o === "auto" || o === "scroll") return el;
  }
  return null;
}
