import { DomUtils, Parser, parseDocument } from 'htmlparser2';

// Parse without creating browser nodes. Rebuild a presentation-only document before
// applying a second boundary (opaque-origin, scriptless iframe with no network).
const elements = new Set(('article aside section main header footer nav div span p br hr h1 h2 h3 h4 h5 h6 ' +
    'pre code kbd samp var mark em i b strong u small sub sup del ins s time address blockquote q cite ' +
    'ol ul li dl dt dd table caption colgroup col thead tbody tfoot tr th td figure figcaption img ' +
    'details summary progress meter style button').split(' '));
const attributes = new Set('id class style title dir lang colspan rowspan scope width height alt start reversed open value min max'.split(' '));
const blocked = new Set('script iframe object embed form template noscript svg math title'.split(' '));
const policy = "default-src 'none'; style-src 'unsafe-inline'; img-src data:; base-uri 'none'; form-action 'none'; frame-src 'none'; connect-src 'none'";
const escape = (s: string) => s.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;').replaceAll('"', '&quot;');

export function staticPreview(source: string) {
    const output = [`<!doctype html><meta charset="utf-8"><meta http-equiv="Content-Security-Policy" content="${policy}">`,
        '<meta name="referrer" content="no-referrer"><style>body{overflow-wrap:anywhere;font:16px/1.65 system-ui;margin:24px} img{max-width:100%}</style>'];
    let skip = 0;
    let css = false;
    const parser = new Parser({
        onopentag(name, attrs) {
            if (skip || blocked.has(name)) { skip++; return; }
            if (!elements.has(name)) return;
            css = name === 'style';
            output.push('<', name);
            for (const [key, value] of Object.entries(attrs)) {
                const raster = name === 'img' && key === 'src' && /^data:image\/(?:png|jpeg|gif|webp);base64,/i.test(value);
                if (raster || attributes.has(key)) output.push(' ', key, '="', escape(value), '"');
            }
            output.push('>');
        },
        ontext(text) {
            if (!skip) output.push(css ? text.replaceAll('<', '\\3c ') : escape(text));
        },
        onclosetag(name) {
            if (skip) { skip--; return; }
            if (name === 'style') css = false;
            if (elements.has(name) && !['br','hr','img','col'].includes(name)) output.push('</', name, '>');
        },
    });
    parser.end(source);
    return output.join('');
}

export interface BusinessCardData {
    /** Text, JSON and attributes are untrusted content. Always pick fields explicitly. */
    text: string;
    attributes: Readonly<Record<string, string>>;
    value: unknown;
}
export function businessCardData(source: string, renderer: string): BusinessCardData | undefined {
    const root = parseDocument(source);
    const node = DomUtils.findOne(tag => tag.name === renderer, root.children);
    if (!node) return;
    const text = DomUtils.textContent(node).trim();
    const { value, ...attrs } = node.attribs;
    const safe = Object.fromEntries(Object.entries(attrs).filter(([key]) =>
        /^[a-z][\w-]*$/.test(key) && !/^(on|style$|href$|src|action$|formaction$)/.test(key)));
    let data: unknown;
    try { data = JSON.parse(value || text); } catch { /* Human-readable body or attribute-only component. */ }
    return { attributes: safe, text, value: data };
}
