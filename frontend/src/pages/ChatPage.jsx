// AI Assistant chat: session sidebar (drawer on mobile), message thread with markdown,
// agent badges and source citations, typing indicator, suggested prompts and disclaimer.
// URL: /chat or /chat/:sessionId
import { useEffect, useRef, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Alert,
  Box,
  Button,
  Chip,
  Divider,
  Drawer,
  IconButton,
  List,
  ListItemButton,
  ListItemText,
  Paper,
  Stack,
  TextField,
  Tooltip,
  Typography,
  useMediaQuery,
} from '@mui/material';
import { useTheme } from '@mui/material/styles';
import AddIcon from '@mui/icons-material/Add';
import SendIcon from '@mui/icons-material/Send';
import DeleteOutlineIcon from '@mui/icons-material/DeleteOutline';
import ForumOutlinedIcon from '@mui/icons-material/ForumOutlined';
import SmartToyOutlinedIcon from '@mui/icons-material/SmartToyOutlined';
import { chatApi } from '../api/chatApi';
import ChatMessage from '../components/chat/ChatMessage';
import TypingIndicator from '../components/chat/TypingIndicator';
import LoadingState from '../components/common/LoadingState';
import ErrorState from '../components/common/ErrorState';
import ConfirmDialog from '../components/common/ConfirmDialog';
import { queryKeys } from '../hooks/queryKeys';
import { useNotify } from '../hooks/useNotify';
import { useDocumentTitle } from '../hooks/useDocumentTitle';
import { MEDICAL_DISCLAIMER, SUGGESTED_PROMPTS } from '../utils/constants';
import { formatRelative } from '../utils/formatters';

const SIDEBAR_WIDTH = 280;

function SessionList({ sessions, activeId, loading, onSelect, onNew, onDelete }) {
  return (
    <Box sx={{ display: 'flex', flexDirection: 'column', height: '100%' }}>
      <Box sx={{ p: 1.5 }}>
        <Button fullWidth variant="contained" startIcon={<AddIcon />} onClick={onNew}>
          New conversation
        </Button>
      </Box>
      <Divider />
      <Box sx={{ flexGrow: 1, overflowY: 'auto' }}>
        {loading ? (
          <Box sx={{ p: 1.5 }}>
            <LoadingState variant="skeleton" rows={4} />
          </Box>
        ) : sessions.length === 0 ? (
          <Typography variant="body2" color="text.secondary" sx={{ p: 2 }}>
            No conversations yet.
          </Typography>
        ) : (
          <List aria-label="Chat sessions" dense>
            {sessions.map((s) => (
              <ListItemButton key={s.id} selected={s.id === activeId} onClick={() => onSelect(s.id)} sx={{ pr: 6, position: 'relative' }}>
                <ListItemText
                  primary={s.title || 'Untitled conversation'}
                  secondary={formatRelative(s.updatedAt || s.createdAt)}
                  primaryTypographyProps={{ noWrap: true }}
                />
                <Tooltip title="Delete conversation">
                  <IconButton
                    size="small"
                    aria-label={`Delete conversation ${s.title || ''}`}
                    sx={{ position: 'absolute', right: 8 }}
                    onClick={(e) => {
                      e.stopPropagation();
                      onDelete(s);
                    }}
                  >
                    <DeleteOutlineIcon fontSize="small" />
                  </IconButton>
                </Tooltip>
              </ListItemButton>
            ))}
          </List>
        )}
      </Box>
    </Box>
  );
}

export default function ChatPage() {
  useDocumentTitle('AI Assistant');
  const { sessionId } = useParams();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const notify = useNotify();
  const theme = useTheme();
  const isDesktop = useMediaQuery(theme.breakpoints.up('md'));
  const [sidebarOpen, setSidebarOpen] = useState(false);
  const [input, setInput] = useState('');
  const [toDelete, setToDelete] = useState(null);
  const bottomRef = useRef(null);

  const sessionsQuery = useQuery({ queryKey: queryKeys.chatSessions, queryFn: chatApi.listSessions });
  const messagesQuery = useQuery({
    queryKey: queryKeys.chatMessages(sessionId),
    queryFn: () => chatApi.listMessages(sessionId),
    enabled: Boolean(sessionId),
  });

  const sendMutation = useMutation({
    mutationFn: async (content) => {
      let id = sessionId;
      if (!id) {
        const created = await chatApi.createSession(content.slice(0, 60));
        id = created.id;
        queryClient.setQueryData(queryKeys.chatMessages(id), []);
        navigate(`/chat/${id}`, { replace: true });
      }
      // Optimistically show the user's message while the AI is thinking.
      queryClient.setQueryData(queryKeys.chatMessages(id), (old = []) => [
        ...old,
        { id: `tmp-${Date.now()}`, role: 'USER', content, createdAt: new Date().toISOString() },
      ]);
      const reply = await chatApi.sendMessage(id, content);
      return { id, reply };
    },
    onSuccess: ({ id, reply }) => {
      queryClient.setQueryData(queryKeys.chatMessages(id), (old = []) => [...old, reply]);
      queryClient.invalidateQueries({ queryKey: queryKeys.chatMessages(id) });
      queryClient.invalidateQueries({ queryKey: queryKeys.chatSessions });
    },
    onError: (err) => notify.error(err, 'The assistant could not respond. Please try again.'),
  });

  const deleteMutation = useMutation({
    mutationFn: (id) => chatApi.deleteSession(id),
    onSuccess: (_, id) => {
      setToDelete(null);
      queryClient.invalidateQueries({ queryKey: queryKeys.chatSessions });
      if (id === sessionId) navigate('/chat');
      notify.success('Conversation deleted');
    },
    onError: (err) => notify.error(err),
  });

  const messages = sessionId ? messagesQuery.data || [] : [];

  useEffect(() => {
    bottomRef.current?.scrollIntoView?.({ behavior: 'smooth', block: 'end' });
  }, [messages.length, sendMutation.isPending]);

  const send = (text) => {
    const content = (text ?? input).trim();
    if (!content || sendMutation.isPending) return;
    setInput('');
    sendMutation.mutate(content);
  };

  const handleKeyDown = (e) => {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      send();
    }
  };

  const sidebar = (
    <SessionList
      sessions={sessionsQuery.data || []}
      activeId={sessionId}
      loading={sessionsQuery.isLoading}
      onSelect={(id) => {
        navigate(`/chat/${id}`);
        setSidebarOpen(false);
      }}
      onNew={() => {
        navigate('/chat');
        setSidebarOpen(false);
      }}
      onDelete={setToDelete}
    />
  );

  return (
    <Paper
      variant="outlined"
      sx={{ display: 'flex', height: { xs: 'calc(100vh - 96px)', sm: 'calc(100vh - 112px)' }, overflow: 'hidden', borderRadius: 4 }}
    >
      {isDesktop ? (
        <Box sx={{ width: SIDEBAR_WIDTH, borderRight: 1, borderColor: 'divider', flexShrink: 0 }}>{sidebar}</Box>
      ) : (
        <Drawer open={sidebarOpen} onClose={() => setSidebarOpen(false)} sx={{ '& .MuiDrawer-paper': { width: SIDEBAR_WIDTH } }}>
          {sidebar}
        </Drawer>
      )}

      <Box sx={{ flexGrow: 1, display: 'flex', flexDirection: 'column', minWidth: 0 }}>
        <Stack direction="row" spacing={1} sx={{ alignItems: 'center', px: 2, py: 1.5, borderBottom: 1, borderColor: 'divider' }}>
          {!isDesktop && (
            <IconButton aria-label="Show conversations" onClick={() => setSidebarOpen(true)}>
              <ForumOutlinedIcon />
            </IconButton>
          )}
          <SmartToyOutlinedIcon color="secondary" aria-hidden="true" />
          <Typography variant="h6" noWrap sx={{ flexGrow: 1 }}>
            {sessionsQuery.data?.find((s) => s.id === sessionId)?.title || 'HealthAI Assistant'}
          </Typography>
        </Stack>

        <Box sx={{ flexGrow: 1, overflowY: 'auto', p: { xs: 1.5, sm: 2.5 } }} aria-live="polite" aria-label="Conversation">
          {sessionId && messagesQuery.isLoading && <LoadingState label="Loading conversation…" />}
          {sessionId && messagesQuery.isError && <ErrorState error={messagesQuery.error} onRetry={messagesQuery.refetch} />}

          {messages.length === 0 && !messagesQuery.isLoading && !sendMutation.isPending && (
            <Stack spacing={2} sx={{ alignItems: 'center', textAlign: 'center', py: { xs: 3, md: 6 } }}>
              <SmartToyOutlinedIcon color="secondary" sx={{ fontSize: 56 }} aria-hidden="true" />
              <Typography variant="h5">How can I help you today?</Typography>
              <Typography color="text.secondary" sx={{ maxWidth: 520 }}>
                Ask about symptoms, your uploaded reports, medications, appointments or healthy habits.
              </Typography>
              <Stack direction="row" useFlexGap spacing={1} sx={{ flexWrap: 'wrap', justifyContent: 'center', maxWidth: 680 }}>
                {SUGGESTED_PROMPTS.map((p) => (
                  <Chip key={p} label={p} onClick={() => send(p)} variant="outlined" clickable />
                ))}
              </Stack>
            </Stack>
          )}

          {messages.map((m) => (
            <ChatMessage key={m.id} message={m} />
          ))}
          {sendMutation.isPending && <TypingIndicator />}
          <div ref={bottomRef} />
        </Box>

        <Box sx={{ p: { xs: 1.5, sm: 2 }, borderTop: 1, borderColor: 'divider' }}>
          <Stack direction="row" spacing={1} sx={{ alignItems: 'flex-end' }}>
            <TextField
              multiline
              maxRows={5}
              placeholder="Type your health question…"
              value={input}
              onChange={(e) => setInput(e.target.value)}
              onKeyDown={handleKeyDown}
              inputProps={{ 'aria-label': 'Message' }}
              size="small"
            />
            <Button
              variant="contained"
              onClick={() => send()}
              disabled={!input.trim() || sendMutation.isPending}
              aria-label="Send message"
              sx={{ minWidth: 48, height: 40 }}
            >
              <SendIcon fontSize="small" />
            </Button>
          </Stack>
          <Alert severity="info" icon={false} sx={{ mt: 1, py: 0, '& .MuiAlert-message': { fontSize: 12 } }}>
            {MEDICAL_DISCLAIMER}
          </Alert>
        </Box>
      </Box>

      <ConfirmDialog
        open={Boolean(toDelete)}
        title="Delete conversation?"
        message="This conversation and all its messages will be permanently deleted."
        confirmLabel="Delete"
        loading={deleteMutation.isPending}
        onConfirm={() => deleteMutation.mutate(toDelete.id)}
        onClose={() => setToDelete(null)}
      />
    </Paper>
  );
}
