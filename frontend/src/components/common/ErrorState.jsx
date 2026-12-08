// Inline error panel for failed queries with a retry button.
import { Alert, Button } from '@mui/material';
import { getErrorMessage } from '../../utils/formatters';

export default function ErrorState({ error, onRetry, title }) {
  return (
    <Alert
      severity="error"
      action={
        onRetry && (
          <Button color="inherit" size="small" onClick={onRetry}>
            Retry
          </Button>
        )
      }
    >
      {title ? `${title}: ` : ''}
      {getErrorMessage(error)}
    </Alert>
  );
}
