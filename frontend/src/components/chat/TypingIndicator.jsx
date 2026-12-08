// Animated "assistant is typing" indicator (three bouncing dots).
import { Avatar, Box, Paper, Stack } from '@mui/material';
import { keyframes } from '@mui/material/styles';
import SmartToyOutlinedIcon from '@mui/icons-material/SmartToyOutlined';

const bounce = keyframes`
  0%, 80%, 100% { transform: scale(0.6); opacity: .4; }
  40% { transform: scale(1); opacity: 1; }
`;

export default function TypingIndicator() {
  return (
    <Stack direction="row" spacing={1.5} sx={{ alignItems: 'center', mb: 2 }} role="status" aria-label="Assistant is typing">
      <Avatar sx={{ bgcolor: 'secondary.main', width: 34, height: 34 }} aria-hidden="true">
        <SmartToyOutlinedIcon fontSize="small" />
      </Avatar>
      <Paper elevation={0} sx={{ px: 2, py: 1.5, borderRadius: 3, bgcolor: 'action.hover', display: 'flex', gap: 0.75 }}>
        {[0, 1, 2].map((i) => (
          <Box
            key={i}
            sx={{
              width: 8,
              height: 8,
              borderRadius: '50%',
              bgcolor: 'text.secondary',
              animation: `${bounce} 1.4s infinite ease-in-out both`,
              animationDelay: `${i * 0.16}s`,
            }}
          />
        ))}
      </Paper>
    </Stack>
  );
}
