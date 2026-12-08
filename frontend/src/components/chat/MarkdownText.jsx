// Lightweight, safe "markdown-ish" renderer for AI replies. Supports headings (#..###),
// bullet & numbered lists, **bold**, *italic*, `code` and paragraphs. Produces React
// elements only (no dangerouslySetInnerHTML), so model output can't inject HTML.
import { Box, Typography } from '@mui/material';

const INLINE_RE = /(\*\*[^*]+\*\*|`[^`]+`|\*[^*\s][^*]*\*|_[^_\s][^_]*_)/g;

function renderInline(text, keyPrefix = 'i') {
  const parts = String(text).split(INLINE_RE).filter((p) => p !== '');
  return parts.map((part, idx) => {
    const key = `${keyPrefix}-${idx}`;
    if (part.startsWith('**') && part.endsWith('**') && part.length > 4) return <strong key={key}>{part.slice(2, -2)}</strong>;
    if (part.startsWith('`') && part.endsWith('`') && part.length > 2) {
      return (
        <Box key={key} component="code" sx={{ px: 0.5, borderRadius: 1, bgcolor: 'action.hover', fontFamily: 'monospace', fontSize: '0.9em' }}>
          {part.slice(1, -1)}
        </Box>
      );
    }
    if (((part.startsWith('*') && part.endsWith('*')) || (part.startsWith('_') && part.endsWith('_'))) && part.length > 2) {
      return <em key={key}>{part.slice(1, -1)}</em>;
    }
    return part;
  });
}

/** Groups lines into blocks: heading, ul, ol or paragraph. */
function parseBlocks(text = '') {
  const lines = String(text).replace(/\r\n/g, '\n').split('\n');
  const blocks = [];
  let para = [];
  let list = null;

  const flushPara = () => {
    if (para.length) blocks.push({ type: 'p', text: para.join(' ') });
    para = [];
  };
  const flushList = () => {
    if (list) blocks.push(list);
    list = null;
  };

  lines.forEach((raw) => {
    const line = raw.trimEnd();
    const heading = line.match(/^(#{1,3})\s+(.*)$/);
    const bullet = line.match(/^\s*[-*â€¢]\s+(.*)$/);
    const numbered = line.match(/^\s*\d+[.)]\s+(.*)$/);

    if (!line.trim()) {
      flushPara();
      flushList();
    } else if (heading) {
      flushPara();
      flushList();
      blocks.push({ type: 'h', level: heading[1].length, text: heading[2] });
    } else if (bullet || numbered) {
      flushPara();
      const type = bullet ? 'ul' : 'ol';
      if (!list || list.type !== type) {
        flushList();
        list = { type, items: [] };
      }
      list.items.push((bullet || numbered)[1]);
    } else {
      flushList();
      para.push(line.trim());
    }
  });
  flushPara();
  flushList();
  return blocks;
}

export default function MarkdownText({ text }) {
  const blocks = parseBlocks(text);
  return (
    <Box sx={{ '& > *:first-of-type': { mt: 0 }, '& > *:last-child': { mb: 0 }, wordBreak: 'break-word' }}>
      {blocks.map((b, i) => {
        if (b.type === 'h') {
          return (
            <Typography key={i} variant={b.level === 1 ? 'h6' : 'subtitle1'} sx={{ fontWeight: 700, mt: 1.5, mb: 0.5 }}>
              {renderInline(b.text, `h${i}`)}
            </Typography>
          );
        }
        if (b.type === 'ul' || b.type === 'ol') {
          return (
            <Box key={i} component={b.type} sx={{ pl: 3, my: 1 }}>
              {b.items.map((item, j) => (
                <Typography key={j} component="li" variant="body2" sx={{ mb: 0.5 }}>
                  {renderInline(item, `l${i}-${j}`)}
                </Typography>
              ))}
            </Box>
          );
        }
        return (
          <Typography key={i} variant="body2" sx={{ my: 1 }}>
            {renderInline(b.text, `p${i}`)}
          </Typography>
        );
      })}
    </Box>
  );
}
