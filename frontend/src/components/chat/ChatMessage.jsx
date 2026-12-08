// One chat bubble: user messages right-aligned, assistant messages left-aligned with
// agent badge, markdown rendering and expandable source citations.
import { useState } from 'react';
import { Avatar, Box, Chip, Collapse, Link, Paper, Stack, Typography } from '@mui/material';
import { alpha } from '@mui/material/styles';
import SmartToyOutlinedIcon from '@mui/icons-material/SmartToyOutlined';
import PersonOutlineIcon from '@mui/icons-material/PersonOutline';
import ArticleOutlinedIcon from '@mui/icons-material/ArticleOutlined';
import MarkdownText from './MarkdownText';
import { AGENT_LABELS } from '../../utils/constants';
import { formatTime, humanize } from '../../utils/formatters';

export function AgentBadge({ agent }) {
  if (!agent) return null;
  return <Chip size="small" color="secondary" variant="outlined" label={AGENT_LABELS[agent] || humanize(agent)} sx={{ height: 22 }} />;
}

export default function ChatMessage({ message }) {
  const isUser = message.role === 'USER';
  const [showSources, setShowSources] = useState(false);
  const sources = message.sources || [];

  return (
    <Stack
      direction={isUser ? 'row-reverse' : 'row'}
      spacing={1.5}
      sx={{ alignItems: 'flex-start', mb: 2 }}
      data-testid={`message-${message.role}`}
    >
      <Avatar sx={{ bgcolor: isUser ? 'primary.main' : 'secondary.main', width: 34, height: 34 }} aria-hidden="true">
        {isUser ? <PersonOutlineIcon fontSize="small" /> : <SmartToyOutlinedIcon fontSize="small" />}
      </Avatar>
      <Box sx={{ maxWidth: { xs: '85%', md: '75%' }, minWidth: 0 }}>
        <Paper
          elevation={0}
          sx={(t) => ({
            px: 2,
            py: 1.25,
            borderRadius: 3,
            borderTopRightRadius: isUser ? 4 : undefined,
            borderTopLeftRadius: isUser ? undefined : 4,
            bgcolor: isUser ? 'primary.main' : alpha(t.palette.text.primary, t.palette.mode === 'dark' ? 0.08 : 0.04),
            color: isUser ? 'primary.contrastText' : 'text.primary',
          })}
        >
          {isUser ? (
            <Typography variant="body2" sx={{ whiteSpace: 'pre-wrap', wordBreak: 'break-word' }}>
              {message.content}
            </Typography>
          ) : (
            <MarkdownText text={message.content} />
          )}
        </Paper>
        <Stack direction="row" spacing={1} sx={{ mt: 0.5, alignItems: 'center', justifyContent: isUser ? 'flex-end' : 'flex-start', flexWrap: 'wrap' }}>
          {!isUser && <AgentBadge agent={message.agent} />}
          {message.createdAt && (
            <Typography variant="caption" color="text.secondary">
              {formatTime(message.createdAt)}
            </Typography>
          )}
          {!isUser && sources.length > 0 && (
            <Link component="button" variant="caption" onClick={() => setShowSources((s) => !s)} aria-expanded={showSources}>
              {showSources ? 'Hide' : 'Show'} {sources.length} source{sources.length > 1 ? 's' : ''}
            </Link>
          )}
        </Stack>
        {sources.length > 0 && (
          <Collapse in={showSources}>
            <Stack spacing={1} sx={{ mt: 1 }}>
              {sources.map((s, i) => (
                <Paper key={`${s.documentId}-${i}`} variant="outlined" sx={{ p: 1.25, borderRadius: 2 }}>
                  <Stack direction="row" spacing={1} sx={{ alignItems: 'center' }}>
                    <ArticleOutlinedIcon fontSize="small" color="primary" />
                    <Typography variant="subtitle2" noWrap>
                      [{i + 1}] {s.title || 'Document'}
                      {s.page !== null && s.page !== undefined ? ` · p.${s.page}` : ''}
                    </Typography>
                    {typeof s.score === 'number' && (
                      <Typography variant="caption" color="text.secondary" sx={{ ml: 'auto' }}>
                        {(s.score * 100).toFixed(0)}% match
                      </Typography>
                    )}
                  </Stack>
                  {s.snippet && (
                    <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 0.5 }}>
                      “{s.snippet}”
                    </Typography>
                  )}
                </Paper>
              ))}
            </Stack>
          </Collapse>
        )}
      </Box>
    </Stack>
  );
}
