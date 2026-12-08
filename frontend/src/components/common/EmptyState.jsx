// Friendly placeholder when a list has no data, with optional call-to-action.
import { Box, Button, Typography } from '@mui/material';
import InboxOutlinedIcon from '@mui/icons-material/InboxOutlined';

export default function EmptyState({ title = 'Nothing here yet', description, icon, actionLabel, onAction, compact = false }) {
  const Icon = icon || InboxOutlinedIcon;
  return (
    <Box
      sx={{
        textAlign: 'center',
        py: compact ? 3 : 6,
        px: 2,
        color: 'text.secondary',
        display: 'flex',
        flexDirection: 'column',
        alignItems: 'center',
        gap: 1,
      }}
    >
      <Icon sx={{ fontSize: compact ? 36 : 56, opacity: 0.5 }} aria-hidden="true" />
      <Typography variant={compact ? 'subtitle1' : 'h6'} color="text.primary">
        {title}
      </Typography>
      {description && (
        <Typography variant="body2" sx={{ maxWidth: 420 }}>
          {description}
        </Typography>
      )}
      {actionLabel && onAction && (
        <Button variant="contained" onClick={onAction} sx={{ mt: 1 }}>
          {actionLabel}
        </Button>
      )}
    </Box>
  );
}
