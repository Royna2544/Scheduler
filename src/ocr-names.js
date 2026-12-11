import {canvasOf} from './ocr-photo.js';

// A personal name may include multiple Latin words, Hangul syllables printed with
// tracking, or both scripts. Keep word separators, but join the tracked Hangul.
export function cleanName(value) {
  let name = String(value ?? '').normalize('NFC')
    .replace(/[^\p{L}\p{M}\p{N}\s·.'’-]+/gu, ' ')
    .trim().replace(/\s+/g, ' ')
    .replace(/(?<=[가-힣]) +(?=[가-힣])/gu, '')
    .replace(/^[.'’·-]+|[.'’·-]+$/gu, '').trim();
  if (/[가-힣]/u.test(name)) name=name.replace(/^[ㅣ|]\s*|\s*[ㅣ|]$/gu,'').trim();
  return name;
}

function makeCell(source, rect) {
  const x = Math.round(rect.x), y = Math.round(rect.y);
  const w = Math.round(rect.width), h = Math.round(rect.height);
  if (w < 3 || h < 3) return null;
  const data = source.getContext('2d', {willReadFrequently: true}).getImageData(x, y, w, h).data;
  const light = new Uint8Array(w*h), histogram = new Uint32Array(256);
  for (let i=0; i<light.length; i++) {
    light[i] = Math.max(data[i*4], data[i*4+1], data[i*4+2]);
    histogram[light[i]]++;
  }
  function percentile(fraction) {
    let seen = 0;
    for (let i=0; i<256; i++) {
      seen += histogram[i];
      if (seen >= fraction*light.length) return i;
    }
    return 255;
  }
  const paper = percentile(.84), foreground = percentile(.035);
  const cut = paper - Math.max(12, Math.min(48, (paper - foreground)*.22));
  const edgeCut = (paper + foreground) / 2;
  let x0=0, x1=w, y0=0, y1=h;
  // Date rails can bleed across the photometric border when the image is resized.
  // Only drop continuous rules; don't shave a fixed percent from each syllable.
  function horizontal(y) {
    let n=0; for(let i=0;i<w;i++) if(light[y*w+i]<edgeCut) n++;
    return n/w>.66;
  }
  function vertical(x) {
    let n=0; for(let j=y0;j<y1;j++) if(light[j*w+x]<edgeCut) n++;
    return n/(y1-y0)>.72;
  }
  const maxEdge = Math.max(2, Math.round(h*.13));
  for (let i=0;i<Math.min(maxEdge,h-2);i++) if(horizontal(i)) y0=i+1;
  for (let i=h-1;i>=Math.max(h-maxEdge,y0+1);i--) if(horizontal(i)) y1=i;
  for (let i=0;i<Math.min(maxEdge,w-2);i++) if(vertical(i)) x0=i+1;
  for (let i=w-1;i>=Math.max(w-maxEdge,x0+1);i--) if(vertical(i)) x1=i;
  x0=Math.max(x0,1); x1=Math.min(x1,w-1); y0=Math.max(y0,1); y1=Math.min(y1,h-1);
  const projections = new Int32Array(w);
  let top=y1, bottom=y0-1;
  for (let j=y0;j<y1;j++) for(let i=x0;i<x1;i++) if(light[j*w+i]<cut) {
    projections[i]++; top=Math.min(top,j); bottom=Math.max(bottom,j);
  }
  if(bottom-top<2) return null;
  const height = bottom-top+1, bands=[];
  let start=null, previous=-1;
  for(let i=x0;i<x1;i++) {
    if(!projections[i]) continue;
    if(start===null) start=i;
    else if(i-previous-1>Math.max(1, Math.floor(height*.16))) {
      bands.push([start,previous+1]); start=i;
    }
    previous=i;
  }
  if(start!==null) bands.push([start,previous+1]);
  if(!bands.length) return null;
  const occupied = bands.reduce((n,[a,b])=>n+b-a,0);
  const distinct = bands.filter(([a,b])=>b-a>=height*.48).length;
  const minHangul = Math.max(1,distinct,Math.floor(occupied/(height*1.27)+.15));
  const aspect = (bands.at(-1)[1] - bands[0][0]) / height;
  const clean = canvasOf(w,h), ctx = clean.getContext('2d');
  const gray = ctx.createImageData(w,h);
  const range = Math.max(35, paper - foreground);
  for(let i=0;i<light.length;i++) {
    const v = Math.max(0,Math.min(255,255*(light[i]-foreground)/range));
    gray.data[i*4]=gray.data[i*4+1]=gray.data[i*4+2]=v; gray.data[i*4+3]=255;
  }
  ctx.putImageData(gray,0,0);
  function render(compact, selected = bands) {
    const pad = 12, gap = Math.max(1, Math.round(height*.095));
    const spans = compact ? selected : [[selected[0][0],selected.at(-1)[1]]];
    const packed = spans.reduce((n,[a,b])=>n+b-a,0) + gap*(spans.length-1);
    const scale = Math.min(8, 43/height, 1120/packed);
    const width = Math.ceil(scale*packed), out = canvasOf(width+2*pad,Math.ceil(scale*height)+2*pad);
    const ctx = out.getContext('2d');
    ctx.fillStyle='white';ctx.fillRect(0,0,out.width,out.height);
    ctx.imageSmoothingEnabled=true;ctx.imageSmoothingQuality='high';
    let pos=0;
    for (const [a,b] of spans) {
      ctx.drawImage(clean,a,top,b-a,height,pad+pos*scale,pad,(b-a)*scale,height*scale);
      pos += b-a+gap;
    }
    return {canvas:out,left:pad,right:pad+width};
  }
  return {render,bands,height,minHangul,aspect};
}

function normalizedTokens(data) {
  const words = (data.blocks ?? []).flatMap(b=>(b.paragraphs ?? [])
    .flatMap(p=>(p.lines ?? []).flatMap(l=>l.words ?? [])));
  words.sort((a,b)=>a.bbox.x0-b.bbox.x0);
  return words;
}

async function readLine(worker, image, mode, kind) {
  await worker.setParameters({tessedit_pageseg_mode:String(mode),tessedit_char_whitelist:'',
    preserve_interword_spaces:'1',user_defined_dpi:'220'});
  const {data} = await worker.recognize(image.canvas,{}, {blocks:true});
  const tokens=normalizedTokens(data);
  const text=cleanName(data.text);
  const joined=cleanName(tokens.map(t=>t.text).join(' '));
  const result = joined.replace(/\s/g,'') === text.replace(/\s/g,'') ? (text || joined) :
    [...joined.replace(/\s/g,'')].length > [...text.replace(/\s/g,'')].length ? joined : text;
  let coverage=0;
  if(tokens.length) {
    const right=Math.max(...tokens.map(t=>t.bbox.x1));
    const left=Math.min(...tokens.map(t=>t.bbox.x0));
    coverage = Math.max(0,Math.min(image.right,right)-Math.max(image.left,left)) / (image.right-image.left);
  }
  // Tesseract can emit a complete plain-text line and omit a word in the block
  // hierarchy. That hierarchy cannot measure the plain-text candidate's coverage.
  if (compactKey(result) !== compactKey(joined)) coverage=null;
  return {text:result,confidence:data.confidence ?? 0,coverage,kind};
}

function onlyHangul(text) { return /^[가-힣]+$/u.test(text); }
function compactKey(text) { return text.replace(/\s+/g,''); }

// Only use isolated components if each band really has the size of one printed
// syllable. A stem separated from the rest of a syllable is not a new character.
async function recoverTrackedSyllables(worker, cell) {
  if (cell.bands.length < 2 || cell.bands.length > 8 ||
      !cell.bands.every(([a,b]) => b-a >= cell.height*.48 && b-a <= cell.height*1.35)) return null;
  const words = [];
  for (const band of cell.bands) {
    const result = await readLine(worker, cell.render(false, [band]), 10, 'syllable');
    if (!/^[가-힣]$/u.test(result.text) || result.confidence < 45) return null;
    words.push(result);
  }
  return {text:words.map(c=>c.text).join(''), coverage:1, kind:'syllables',
    confidence:Math.min(...words.map(c=>c.confidence))};
}

// An identical prefix in multiple passes must not outvote an observation spanning the actual ink.
export function selectName(candidates, minHangul, aspect) {
  const minConfidence = 68;
  const groups = new Map();
  for (const c of candidates.filter(c=>c.text)) {
    const key=compactKey(c.text);
    if(!groups.has(key)) groups.set(key,[]);
    groups.get(key).push(c);
  }
  const ranking=[];
  for (const [key, group] of groups) {
    const measured = group.filter(c=>c.coverage != null);
    const coverage = measured.length ? Math.max(...measured.map(c=>c.coverage)) : null;
    // Confidence and span must come from the same pass to establish completeness.
    const supportedCoverage = Math.max(0, ...measured.filter(c=>c.confidence>=minConfidence).map(c=>c.coverage));
    const conf = Math.max(...group.map(c=>c.confidence));
    const short = (onlyHangul(key) && key.length<minHangul) || ([...key].length===1 && aspect>1.55);
    const votes = new Set(group.map(c=>['natural','compact','raw-line'].includes(c.kind)?'cell-line':c.kind)).size;
    const mixed = /[A-Za-z]/u.test(key) && /[가-힣]/u.test(key);
    const mixedEvidence = mixed && group.some(c=>c.confidence>=78 && ['atlas','binary-atlas','natural'].includes(c.kind));
    const score = (short ? -190 : 0) + (coverage!==null && coverage<.56 ? -60 : 0) +
      31*(coverage ?? .74) + conf*.55 + 14*votes + (mixedEvidence?12:0);
    // Preserve meaningful word breaks from the uncompressed line. Compacted Korean
    // renderings intentionally suppress tracking and aren't a source for Latin spacing.
    const spaced = group.find(c=>c.kind==='natural' && c.text.includes(' ')) ??
      group.find(c=>c.text.includes(' ')) ?? group[0];
    ranking.push({key,name:spaced.text,score,short,coverage,supportedCoverage,confidence:conf,votes});
  }
  ranking.sort((a,b)=>b.score-a.score);
  // Allow 15 percentage points for bounding-box variation between renderings.
  const widest = Math.max(0, ...ranking.filter(r=>!r.short).map(r=>r.coverage ?? 0));
  const fullReadings = ranking.filter(r=>!r.short && r.supportedCoverage>=.75);
  const finalists = fullReadings.filter(r=>r.supportedCoverage>=widest - .15);
  // A much wider, low-confidence pass calls for review. Keep the supported spelling
  // as the suggestion even when that pass puts it outside the coverage margin.
  const first = finalists[0] ?? fullReadings[0] ?? ranking[0];
  // Votes can order suggestions. Unexplained competing text still needs review.
  const uncertain = finalists.length !== 1 || ranking.some(r=>
    !r.short && r.confidence>=minConfidence && !first.key.includes(r.key) &&
    (r.votes>=2 || first.score - r.score<16));
  return {name:first?.name || '',uncertain};
}

export async function readNames(worker, source, rects, normal, binary) {
  const output=[];
  const retry=[];
  for (let i=0;i<rects.length;i++) {
    const cell = makeCell(source,rects[i]);
    if (!worker || !cell) { output.push({name:'',uncertain:true}); continue; }
    const candidates = [
      {text:cleanName(normal[i].word),confidence:normal[i].confidence,coverage:null,kind:'atlas'},
      {text:cleanName(binary[i].word),confidence:binary[i].confidence,coverage:null,kind:'binary-atlas'},
    ];
    const natural=cell.render(false);
    candidates.push(await readLine(worker,natural,7,'natural'));
    // Repack the original pixels at a normal inter-glyph spacing, especially for
    // spreadsheet cells with distributed alignment. No characters are synthesized.
    const packed=cell.render(true);
    candidates.push(await readLine(worker,packed,7,'compact'));
    let chosen=selectName(candidates,cell.minHangul,cell.aspect);
    if (chosen.uncertain || candidates[2].text!==candidates[3].text) {
      candidates.push(await readLine(worker,packed,13,'raw-line'));
      chosen=selectName(candidates,cell.minHangul,cell.aspect);
    }
    const keys = new Set(candidates.filter(c=>c.confidence>=55).map(c=>compactKey(c.text)).filter(Boolean));
    const mixed = candidates.some(c=>c.confidence>=60 && /[가-힣]/.test(c.text) && /[A-Za-z]/.test(c.text));
    if (!mixed && (chosen.uncertain || keys.size>1 || cell.height<11) && candidates.some(c=>/[가-힣]/.test(c.text))) {
      retry.push({i,cell,candidates,packed,natural});
    }
    output.push(chosen);
  }
  if (retry.length) {
    // Both language packs are already local. A Korean-only pass avoids substituting
    // Latin letters for small Hangul strokes; preserve the bilingual result set.
    try {
      await worker.reinitialize('kor');
      for (const {i,cell,candidates,packed,natural} of retry) {
        candidates.push(await readLine(worker,natural,7,'korean'));
        candidates.push(await readLine(worker,packed,13,'korean'));
        let chosen=selectName(candidates,cell.minHangul,cell.aspect);
        if (chosen.uncertain && (chosen.name.length < cell.minHangul || !chosen.name)) {
          const syllables = await recoverTrackedSyllables(worker,cell);
          if (syllables) {
            candidates.push(syllables);
            chosen=selectName(candidates,cell.minHangul,cell.aspect);
          }
        }
        output[i]=chosen;
      }
    } finally {
      await worker.reinitialize(['kor','eng']);
    }
  }
  // A high OCR language-model score cannot restore strokes lost to downsampling.
  // Keep the best full-length reading, and require comparison against the source.
  for (let i=0; i<output.length; i++) {
    if (rects[i].height < 17) output[i].uncertain=true;
  }
  return output;
}
