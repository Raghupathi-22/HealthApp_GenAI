// Profile page: view account info and update fullName, phone, dateOfBirth, gender via PUT /users/me.
import { useEffect } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Avatar, Box, Button, Card, CardContent, CardHeader, Chip, Grid, MenuItem, Stack, TextField, Typography } from '@mui/material';
import { authApi } from '../api/authApi';
import PageHeader from '../components/common/PageHeader';
import LoadingState from '../components/common/LoadingState';
import ErrorState from '../components/common/ErrorState';
import { useAuth } from '../context/AuthContext';
import { queryKeys } from '../hooks/queryKeys';
import { useNotify } from '../hooks/useNotify';
import { useDocumentTitle } from '../hooks/useDocumentTitle';
import { formatDate, humanize, initials } from '../utils/formatters';

const GENDERS = ['MALE', 'FEMALE', 'OTHER', 'PREFER_NOT_TO_SAY'];

const schema = z.object({
  fullName: z.string().trim().min(2, 'Full name must be at least 2 characters').max(100),
  phone: z
    .string()
    .trim()
    .regex(/^$|^\+?[0-9\s-]{7,20}$/, 'Enter a valid phone number')
    .optional(),
  dateOfBirth: z.string().optional(),
  gender: z.string().optional(),
});

export default function ProfilePage() {
  useDocumentTitle('Profile');
  const { user, updateUser } = useAuth();
  const queryClient = useQueryClient();
  const notify = useNotify();

  const meQuery = useQuery({ queryKey: queryKeys.me, queryFn: authApi.getMe, placeholderData: user || undefined });
  const me = meQuery.data;

  const {
    control,
    register,
    handleSubmit,
    reset,
    formState: { errors, isDirty },
  } = useForm({ resolver: zodResolver(schema), defaultValues: { fullName: '', phone: '', dateOfBirth: '', gender: '' } });

  useEffect(() => {
    if (me) {
      reset({ fullName: me.fullName || '', phone: me.phone || '', dateOfBirth: me.dateOfBirth || '', gender: me.gender || '' });
    }
  }, [me, reset]);

  const mutation = useMutation({
    mutationFn: (values) =>
      authApi.updateMe({
        fullName: values.fullName,
        phone: values.phone || null,
        dateOfBirth: values.dateOfBirth || null,
        gender: values.gender || null,
      }),
    onSuccess: (updated) => {
      queryClient.setQueryData(queryKeys.me, updated);
      updateUser(updated);
      notify.success('Profile updated');
    },
    onError: (err) => notify.error(err),
  });

  if (meQuery.isLoading) return <LoadingState />;

  return (
    <Box>
      <PageHeader title="Profile" subtitle="Manage your personal information." />
      {meQuery.isError && (
        <Box sx={{ mb: 2 }}>
          <ErrorState error={meQuery.error} onRetry={meQuery.refetch} />
        </Box>
      )}
      <Grid container spacing={2.5}>
        <Grid item xs={12} md={4}>
          <Card>
            <CardContent>
              <Stack spacing={1.5} sx={{ alignItems: 'center', textAlign: 'center' }}>
                <Avatar sx={{ width: 88, height: 88, fontSize: 32, bgcolor: 'primary.main' }}>{initials(me?.fullName)}</Avatar>
                <Typography variant="h6">{me?.fullName}</Typography>
                <Typography color="text.secondary">{me?.email}</Typography>
                {me?.role && <Chip label={humanize(me.role)} color="secondary" size="small" />}
                <Typography variant="caption" color="text.secondary">
                  Member since {formatDate(me?.createdAt)}
                </Typography>
              </Stack>
            </CardContent>
          </Card>
        </Grid>
        <Grid item xs={12} md={8}>
          <Card>
            <CardHeader title="Personal details" titleTypographyProps={{ variant: 'h6' }} />
            <CardContent sx={{ pt: 0 }}>
              <Grid container spacing={2} component="form" onSubmit={handleSubmit((v) => mutation.mutate(v))} noValidate aria-label="Profile form">
                <Grid item xs={12} sm={6}>
                  <TextField label="Full name" {...register('fullName')} error={Boolean(errors.fullName)} helperText={errors.fullName?.message} />
                </Grid>
                <Grid item xs={12} sm={6}>
                  <TextField label="Email" value={me?.email || ''} disabled helperText="Email cannot be changed" />
                </Grid>
                <Grid item xs={12} sm={6}>
                  <TextField label="Phone" type="tel" {...register('phone')} error={Boolean(errors.phone)} helperText={errors.phone?.message} />
                </Grid>
                <Grid item xs={12} sm={6}>
                  <TextField label="Date of birth" type="date" InputLabelProps={{ shrink: true }} {...register('dateOfBirth')} />
                </Grid>
                <Grid item xs={12} sm={6}>
                  <Controller
                    name="gender"
                    control={control}
                    render={({ field }) => (
                      <TextField select label="Gender" {...field}>
                        <MenuItem value="">Not specified</MenuItem>
                        {GENDERS.map((g) => (
                          <MenuItem key={g} value={g}>
                            {humanize(g)}
                          </MenuItem>
                        ))}
                      </TextField>
                    )}
                  />
                </Grid>
                <Grid item xs={12}>
                  <Stack direction="row" spacing={1} sx={{ justifyContent: 'flex-end' }}>
                    <Button onClick={() => reset()} disabled={!isDirty || mutation.isPending}>
                      Reset
                    </Button>
                    <Button type="submit" variant="contained" disabled={!isDirty || mutation.isPending}>
                      {mutation.isPending ? 'Saving…' : 'Save changes'}
                    </Button>
                  </Stack>
                </Grid>
              </Grid>
            </CardContent>
          </Card>
        </Grid>
      </Grid>
    </Box>
  );
}
