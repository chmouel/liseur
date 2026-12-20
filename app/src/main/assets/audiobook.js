// Normalization version 1. Offsets count UTF-16 units in the NFC chapter.
(() => {
  if (window.liseurAudio) return;
  const blocks = new Set("p li div h1 h2 h3 h4 h5 h6 br section article blockquote pre dt dd td th figcaption".split(" "));
  const whitespace = /[\t\n\v\f\r \u0085\u00a0\u1680\u2000-\u200a\u2028\u2029\u202f\u205f\u3000]/;
  let text = "", points = [], spans = [], raw = "", pending = [], group = 0;
  let dirty = true, layer, style, painted;

  function append(c, first, last) {
    text += c;
    for (let i = 0; i < c.length; i++) points.push({ first, last });
  }

  function flush() {
    if (!raw) return;
    let space = null, started = false;
    // Keep every UTF-16 unit of a grapheme on the same DOM range.
    function emit(piece, index) {
      if (whitespace.test(piece[0])) {
        if (started && !space) space = pending[index];
        return;
      }
      if (!started && text) append("\n", null, null);
      if (space) append(" ", space, space);
      started = true;
      space = null;
      append(piece.normalize("NFC"), pending[index], pending[index + piece.length - 1]);
    }
    if (/^[\x00-\x7f]*$/.test(raw)) {
      for (let i = 0; i < raw.length; i++) emit(raw[i], i);
    } else if (typeof Intl.Segmenter === "function") {
      for (const part of new Intl.Segmenter().segment(raw)) emit(part.segment, part.index);
    } else {
      for (const part of raw.matchAll(/\P{M}\p{M}*|\p{M}/gu)) emit(part[0], part.index);
    }
    raw = "";
    pending = [];
    group++;
  }

  function walk(node) {
    if (node.nodeType === 3) {
      raw += node.data;
      for (let i = 0; i < node.length; i++) pending.push({ node, i, group });
      return;
    }
    if (node.nodeType !== 1) return;
    const name = node.localName.toLowerCase();
    if (["head", "style", "script", "template"].includes(name) || node.hasAttribute("hidden") ||
        node.getAttribute("aria-hidden") === "true" ||
        /(?:^|\s)(noteref|footnote|endnote)(?:\s|$)/.test(node.getAttributeNS("http://www.idpf.org/2007/ops", "type") || node.getAttribute("epub:type") || "")) {
      group++;
      return;
    }
    if (blocks.has(name)) flush();
    for (const child of node.childNodes) walk(child);
    if (blocks.has(name)) flush();
  }

  function index() {
    text = ""; points = []; spans = [];
    walk(document.body);
    flush();
    for (let i = 0; i < points.length; i++) {
      const first = points[i].first;
      if (!first) continue;
      const prev = spans[spans.length - 1];
      if (prev && prev.node === first.node) prev.end = i + 1;
      else spans.push({ node: first.node, start: i, end: i + 1 });
    }
    if (!painted?.fragment) painted = null;
    dirty = false;
  }

  function range(a, b) {
    const r = document.createRange();
    r.setStart(a.node, a.i);
    r.setEnd(b.node, b.i + 1);
    return r;
  }

  function ranges(start, end) {
    const result = [];
    let a, b;
    for (let i = start; i < end; i++) {
      const p = points[i];
      if (!p || !p.first) continue;
      if (a && p.first.group !== b.group) {
        result.push(range(a, b));
        a = null;
      }
      if (!a) a = p.first;
      b = p.last;
    }
    if (a) result.push(range(a, b));
    return result;
  }

  const visible = r => Array.from(r.getClientRects()).some(b =>
    b.width > 0 && b.height > 0 && b.right > 0 && b.bottom > 0 &&
    b.left < innerWidth && b.top < innerHeight);

  function viewport(selection) {
    let first = -1, last = -1;
    const selected = selection && window.getSelection();
    const target = selected && selected.rangeCount && !selected.isCollapsed && selected.getRangeAt(0);
    if (selection && !target) return null;
    for (const span of spans) {
      if (target ? !target.intersectsNode(span.node) :
          !visible(range(points[span.start].first, points[span.end - 1].last))) continue;
      for (let i = span.start; i < span.end; i++) {
        const p = points[i];
        if (target ? target.comparePoint(p.first.node, p.first.i) === 0 &&
            !(p.first.node === target.endContainer && p.first.i === target.endOffset) : visible(range(p.first, p.last))) {
          if (first < 0) first = i;
          last = i;
        }
      }
    }
    if (first < 0 && !target) return null;
    const prefix = document.createRange();
    prefix.selectNodeContents(document.body);
    function offset(p, extra) {
      prefix.setEnd(p.node, p.i + extra);
      return prefix.toString().length;
    }
    // Explicit overlay targets can include notes excluded by server normalization.
    if (target) {
      prefix.setEnd(target.startContainer, target.startOffset);
      const start = prefix.toString().length;
      return [first, last, start, start + target.toString().length - 1];
    }
    return [first, last, offset(points[first].first, 0), offset(points[last].last, 1) - 1];
  }

  function anchor(start, end, p = points[start].first) {
    let el = p.node.parentElement;
    while (el && el !== document.body && !blocks.has(el.localName)) el = el.parentElement;
    if (!el) return null;
    const block = el;
    const selector = [];
    while (el && el !== document.body) {
      selector.unshift(":nth-child(" + (Array.prototype.indexOf.call(el.parentElement.children, el) + 1) + ")");
      el = el.parentElement;
    }
    const prefix = document.createRange();
    prefix.selectNodeContents(block);
    prefix.setEnd(p.node, p.i);
    const suffix = document.createRange();
    suffix.selectNodeContents(block);
    suffix.setStart(p.node, p.i);
    return { cssSelector: ["body", ...selector].join(" > "), before: prefix.toString().slice(-60),
      highlight: suffix.toString().slice(0, Math.min(64, end - start)), after: "" };
  }

  function clear() {
    painted = null;
    if (window.CSS && CSS.highlights) {
      CSS.highlights.delete("liseur-passage");
      CSS.highlights.delete("liseur-word");
    }
    if (layer) layer.remove();
  }
  const observer = new MutationObserver(list => {
    if (list.some(m => m.type !== "childList" || [...m.addedNodes, ...m.removedNodes]
        .some(n => n !== layer && n.nodeType !== 8 && (n.nodeType === 3 || n.textContent)))) dirty = true;
  });
  observer.observe(document.body, { childList: true, subtree: true, characterData: true,
    attributes: true, attributeFilter: ["hidden", "aria-hidden", "epub:type"] });

  window.liseurAudio = (action, start, end, quote, word, fragment, lastFragment = fragment) => {
    if (action === "clear") { clear(); return; }
    // Before any reindex, which forgets the painted passage: a mark left on
    // screen while paused must still answer after the page has mutated.
    if (action === "hit") {
      if (!painted) return false;
      const vw = window.innerWidth || document.documentElement.clientWidth;
      const vh = window.innerHeight || document.documentElement.clientHeight;
      if (!vw || !vh) return false;
      const fx = start, fy = end;
      const px = fx * vw, py = fy * vh, slop = 8;
      return (painted.ranges || ranges(painted.start, painted.end)).some(r =>
        Array.from(r.getClientRects()).some(b =>
          b.width > 0 && b.height > 0 && b.right > 0 && b.bottom > 0 && b.left < vw && b.top < vh &&
          px >= b.left - slop && px <= b.right + slop && py >= b.top - slop && py <= b.bottom + slop));
    }
    if (dirty && !fragment) index();
    if (action === "page" || action === "selection") return viewport(action === "selection");
    const focus = word ? word[0] : start;
    let first, marks, wordMarks;
    if (fragment) {
      // Overlay offsets count raw text, including notes and formatting whitespace.
      // Resolve both highlights by ID, independently of the server transcript index.
      const element = document.getElementById(word ? word[2] : fragment);
      if (!element || !element.textContent.trim()) { clear(); return null; }
      const walker = document.createTreeWalker(element, NodeFilter.SHOW_TEXT);
      let node;
      while ((node = walker.nextNode()) && !node.data.trim()) {}
      if (!node) { clear(); return null; }
      first = { node, i: node.data.search(/\S/) };
      if (action === "paint") {
        const head = document.getElementById(fragment);
        const tail = document.getElementById(lastFragment);
        if (word) {
          const active = document.createRange();
          active.selectNodeContents(element);
          wordMarks = [active];
        }
        if (head && tail && painted?.head === head && painted.tail === tail &&
            painted.start === start && painted.end === end) {
          marks = painted.ranges;
        } else {
          const mark = document.createRange();
          if (head && tail) {
            mark.setStart(head, 0);
            mark.setEnd(tail, tail.childNodes.length);
          }
          if (mark.collapsed || !mark.intersectsNode(element)) mark.selectNodeContents(element);
          marks = [mark];
        }
      }
    } else {
      if (text.slice(start, end) !== quote || !points[start]?.first) { clear(); return null; }
      first = points[focus].first;
    }
    if (action === "anchor") return anchor(focus, fragment && word ? word[1] : end, first);
    const width = fragment && first.node.data.codePointAt(first.i) > 0xffff ? 2 : 1;
    const inView = visible(range(first, fragment ? { node: first.node, i: first.i + width - 1 } : points[focus].last));
    if (action === "visible") return inView;
    if (window.CSS && CSS.highlights && window.Highlight) {
      if (!style) {
        style = document.createElement("style");
        style.textContent = "::highlight(liseur-passage){background:rgba(255,185,20,.32)}" +
          "::highlight(liseur-word){background:rgba(245,146,0,.72)}";
        document.head.appendChild(style);
      }
      if (fragment ? marks !== painted?.ranges : !painted || painted.fragment || painted.start !== start || painted.end !== end) {
        if (!marks) marks = ranges(start, end);
        CSS.highlights.set("liseur-passage", new Highlight(...marks));
        painted = { start, end, fragment, ranges: marks,
          head: marks[0]?.startContainer, tail: marks[0]?.endContainer };
      }
      CSS.highlights.delete("liseur-word");
      if (word) {
        const active = new Highlight(...(wordMarks || ranges(word[0], word[1])));
        active.priority = 1;
        CSS.highlights.set("liseur-word", active);

      }
    } else {
      clear();
      layer = document.createElement("div");
      layer.setAttribute("aria-hidden", "true");
      layer.style.cssText = "position:absolute;top:0;left:0;pointer-events:none;width:0;height:0";
      document.body.appendChild(layer);
      const origin = layer.getBoundingClientRect();
      if (!marks) marks = ranges(start, end);
      function draw(rects, color) {
        for (const r of rects) for (const b of r.getClientRects()) {
          const box = document.createElement("span");
          box.style.cssText = "position:absolute;background:" + color + ";left:" + (b.left-origin.left) +
            "px;top:" + (b.top-origin.top) + "px;width:" + b.width + "px;height:" + b.height + "px";
          layer.appendChild(box);
        }
      }
      draw(marks, "rgba(255,185,20,.32)");
      if (wordMarks) draw(wordMarks, "rgba(245,146,0,.72)");
      painted = { start, end, fragment, ranges: marks };
    }
    return inView;
  };
})();
