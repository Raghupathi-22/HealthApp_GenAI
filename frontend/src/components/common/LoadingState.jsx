// Generic loading indicator: centered spinner (default) or skeleton rows.
import { Box, CircularProgress, Skeleton, Stack, Typography } from '@mui/material';

export default function LoadingState({ label = 'Loading…', variant = 'spinner', rows = 3, minHeight = 200 }) {
  if (variant === 'skeleton') {
    return (
      <Stack spacing={1.5} aria-busy="true" aria-label={label}>
        {Array.from({ length: rows }).map((_, i) => (
          <Skeleton key={i} variant="rounded" height={56} />
        ))}
      </Stack>
    );
  }
  return (
    <Box
      role="status"
      aria-live="polite"
      sx={{ display: 'flex', flexDirection: 'column', alignItems: 'center', justifyContent: 'center', minHeight, gap: 2 }}
    >
      <CircularProgress aria-label={label} />
      <Typography variant="body2" color="text.secondary">
        {label}
      </Typography>
    </Box>
  );
}
