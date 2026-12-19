/**
 * Review R-12 (b411): finds the English text written into the screens, the way the Kiswahili runtime (jsx-runtime.ts)
 * will meet it: text between tags, the label props it translates, strings and templates placed as children, and tr('…')
 * calls. A template such as `${n} students waiting` becomes the pattern "{0} students waiting", as the dictionary writes it.
 */
import ts from 'typescript';

export const LABEL_PROPS = new Set(['label', 'title', 'placeholder', 'helperText', 'aria-label', 'alt', 'subtitle', 'primary',
  'secondary', 'headerName', 'description', 'emptyText', 'message', 'tooltip', 'caption', 'heading', 'hint', 'noOptionsText',
  'loadingText', 'labelRowsPerPage', 'confirmLabel', 'actionLabel']);

/** Raw text elements: the runtime leaves their children as written. */
const RAW = new Set(['code', 'pre', 'kbd', 'samp', 'script', 'style']);

export interface Found { text: string; file: string; line: number }

/** Worth a dictionary entry: has a word of English in it (two letters in a row), not a code, path or single symbol. */
export function isUiText(s: string): boolean {
  const t = s.replace(/\s+/g, ' ').trim();
  if (t.length < 2 || t.length > 400) return false;
  if (!/[A-Za-z]{2}/.test(t.replace(/\{\d\}/g, ''))) return false;
  if (/^(https?:|mailto:|tel:|\/|#|\.)/.test(t)) return false;
  if (/^[A-Z0-9_/.\-:{} ]+$/.test(t) && !/ [a-z]/.test(t) && t.length <= 12) return false;   // codes and acronyms: CA, SE, NTA 4, TZS
  if (/^\{\d\}$/.test(t)) return false;
  return true;
}

/** Text between tags reaches React with its HTML entities decoded. */
const ENTITY: Record<string, string> = { quot: '"', apos: "'", amp: '&', lt: '<', gt: '>', nbsp: ' ', middot: '·', rsquo: '’', lsquo: '‘', rarr: '→', larr: '←', hellip: '…', ndash: '–', mdash: '—' };
function entities(s: string): string {
  return s.replace(/&(#\d+|#x[0-9a-f]+|\w+);/gi, (m, e: string) => e[0] === '#'
    ? String.fromCodePoint(e[1] === 'x' || e[1] === 'X' ? parseInt(e.slice(2), 16) : Number(e.slice(1))) : ENTITY[e] ?? m);
}

function template(node: ts.TemplateExpression | ts.NoSubstitutionTemplateLiteral): string {
  if (ts.isNoSubstitutionTemplateLiteral(node)) return node.text;
  let s = node.head.text;
  node.templateSpans.forEach((span, i) => { s += `{${i}}` + span.literal.text; });
  return s;
}

/** The string a child or prop value stands for, when it is written out in the code. */
function literal(e: ts.Expression | undefined): string | null {
  if (!e) return null;
  while (ts.isParenthesizedExpression(e)) e = e.expression;
  if (ts.isStringLiteral(e)) return e.text;
  if (ts.isNoSubstitutionTemplateLiteral(e) || ts.isTemplateExpression(e)) return template(e);
  return null;
}

/** Strings a conditional child may show: `{busy ? 'Saving…' : 'Save'}` gives both. */
function branches(e: ts.Expression): string[] {
  while (ts.isParenthesizedExpression(e)) e = e.expression;
  if (ts.isConditionalExpression(e)) return [...branches(e.whenTrue), ...branches(e.whenFalse)];
  if (ts.isBinaryExpression(e) && (e.operatorToken.kind === ts.SyntaxKind.BarBarToken || e.operatorToken.kind === ts.SyntaxKind.QuestionQuestionToken
    || e.operatorToken.kind === ts.SyntaxKind.AmpersandAmpersandToken)) return [...branches(e.left), ...branches(e.right)];
  const l = literal(e);
  return l == null ? [] : [l];
}

function tagName(n: ts.JsxElement | ts.JsxSelfClosingElement): string {
  const t = ts.isJsxElement(n) ? n.openingElement.tagName : n.tagName;
  return t.getText();
}

export function extract(file: string, source: string): Found[] {
  const sf = ts.createSourceFile(file, source, ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX);
  const out: Found[] = [];
  const add = (text: string, node: ts.Node) => {
    const t = entities(text).replace(/\s+/g, ' ').trim();
    if (isUiText(t)) out.push({ text: t, file, line: sf.getLineAndCharacterOfPosition(node.getStart()).line + 1 });
  };
  const visit = (n: ts.Node) => {
    if (ts.isJsxElement(n)) {
      if (RAW.has(tagName(n))) return;
      for (const c of n.children) {
        if (ts.isJsxText(c)) add(c.text, c);
        else if (ts.isJsxExpression(c) && c.expression) branches(c.expression).forEach((s) => add(s, c));
      }
    }
    if (ts.isJsxAttribute(n) && LABEL_PROPS.has(n.name.getText())) {
      const init = n.initializer;
      if (init && ts.isStringLiteral(init)) add(init.text, init);
      else if (init && ts.isJsxExpression(init) && init.expression) branches(init.expression).forEach((s) => add(s, init));
    }
    if (ts.isCallExpression(n) && ts.isIdentifier(n.expression) && (n.expression.text === 'tr' || n.expression.text === 'translateUi')) {
      branches(n.arguments[0]).forEach((s) => add(s, n));
    }
    ts.forEachChild(n, visit);
  };
  visit(sf);
  return out;
}
