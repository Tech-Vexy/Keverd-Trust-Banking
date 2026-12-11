-- Supabase SQL Editor. Safe to re-run; existing devices are grandfathered as trusted.
-- All mutating entry points are service_role-only SECURITY DEFINER RPCs.

create table if not exists public.devices (
  user_id uuid not null references auth.users on delete cascade,
  device_id text not null,
  first_seen timestamptz not null default now(),
  last_seen timestamptz not null default now(),
  logins integer not null default 0,
  trust_status text not null default 'pending',
  verified_at timestamptz,
  primary key (user_id, device_id),
  constraint devices_trust_status_check check (trust_status in ('pending', 'trusted'))
);

create table if not exists public.logins (
  id bigserial primary key,
  user_id uuid references auth.users on delete cascade,
  device_id text,
  ip text,
  ua text,
  status text,
  action text,
  kind text not null default 'login',
  reasons jsonb not null default '[]'::jsonb,
  challenge_id uuid,
  confirmed_at timestamptz,
  created_at timestamptz not null default now()
);

create table if not exists public.verification_events (
  event_id uuid primary key,
  user_id uuid not null references auth.users on delete cascade,
  device_id text not null,
  action text not null,
  kind text not null,
  keverd_first_seen timestamptz,
  keverd_last_seen timestamptz,
  keverd_times_seen bigint,
  consumed_at timestamptz not null default now(),
  constraint verification_events_kind_check check (kind in ('login', 'recheck', 'payment')),
  constraint verification_events_action_check check (action in ('allow', 'soft_challenge', 'hard_challenge', 'block'))
);

create table if not exists public.device_challenges (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null,
  device_id text not null,
  kind text not null,
  action text not null,
  first_device boolean not null default false,
  ip text,
  reasons jsonb not null default '[]'::jsonb,
  risk_score numeric,
  trust_score numeric,
  country text,
  keverd_times_seen bigint,
  created_at timestamptz not null default now(),
  expires_at timestamptz not null default (now() + interval '10 minutes'),
  consumed_at timestamptz,
  foreign key (user_id, device_id) references public.devices(user_id, device_id) on delete cascade,
  constraint device_challenges_kind_check check (kind in ('login', 'recheck')),
  constraint device_challenges_action_check check (action in ('allow', 'soft_challenge', 'hard_challenge'))
);

create table if not exists public.demo_payments (
  id bigserial primary key,
  user_id uuid not null references auth.users on delete cascade,
  event_id uuid not null unique references public.verification_events(event_id) on delete restrict,
  device_id text not null,
  amount_cents integer not null,
  reference text unique,
  status text not null,
  action text not null,
  reasons jsonb not null default '[]'::jsonb,
  ip text,
  created_at timestamptz not null default now(),
  constraint demo_payments_amount_check check (amount_cents between 100 and 10000),
  constraint demo_payments_status_check check (status in ('succeeded', 'denied')),
  constraint demo_payments_reference_check check (
    (status = 'succeeded' and reference is not null) or
    (status = 'denied' and reference is null)
  )
);

-- In-place migrations for the original schema.
alter table public.devices add column if not exists trust_status text;
alter table public.devices add column if not exists verified_at timestamptz;
update public.devices set trust_status = 'trusted' where trust_status is null;
update public.devices set verified_at = coalesce(verified_at, last_seen) where trust_status = 'trusted';
alter table public.devices alter column trust_status set default 'pending';
alter table public.devices alter column trust_status set not null;
alter table public.devices alter column logins set default 0;

alter table public.logins add column if not exists kind text;
alter table public.logins add column if not exists reasons jsonb;
alter table public.logins add column if not exists challenge_id uuid;
alter table public.logins add column if not exists confirmed_at timestamptz;
update public.logins set kind = 'login' where kind is null;
update public.logins set reasons = '[]'::jsonb where reasons is null;
alter table public.logins alter column kind set default 'login';
alter table public.logins alter column kind set not null;
alter table public.logins alter column reasons set default '[]'::jsonb;
alter table public.logins alter column reasons set not null;

do $migration$
begin
  if not exists (select 1 from pg_constraint where conrelid = 'public.devices'::regclass and conname = 'devices_trust_status_check') then
    alter table public.devices add constraint devices_trust_status_check
      check (trust_status in ('pending', 'trusted')) not valid;
  end if;
  if not exists (select 1 from pg_constraint where conrelid = 'public.logins'::regclass and conname = 'logins_kind_check') then
    alter table public.logins add constraint logins_kind_check check (kind in ('login', 'recheck')) not valid;
  end if;
  if not exists (select 1 from pg_constraint where conrelid = 'public.logins'::regclass and conname = 'logins_challenge_fk') then
    alter table public.logins add constraint logins_challenge_fk
      foreign key (challenge_id) references public.device_challenges(id) on delete set null not valid;
  end if;
end
$migration$;

create index if not exists logins_user_created_idx on public.logins(user_id, created_at desc, id desc);
create index if not exists device_challenges_device_idx on public.device_challenges(user_id, device_id, created_at desc);
create index if not exists verification_events_user_idx on public.verification_events(user_id, consumed_at desc);
create index if not exists demo_payments_user_created_idx on public.demo_payments(user_id, created_at desc);

alter table public.devices enable row level security;
alter table public.logins enable row level security;
alter table public.verification_events enable row level security;
alter table public.device_challenges enable row level security;
alter table public.demo_payments enable row level security;

drop policy if exists "own devices" on public.devices;
drop policy if exists "own logins" on public.logins;
drop policy if exists "own verification events" on public.verification_events;
drop policy if exists "own device challenges" on public.device_challenges;
drop policy if exists "own demo payments" on public.demo_payments;
create policy "own devices" on public.devices for select to authenticated using (auth.uid() = user_id);
create policy "own logins" on public.logins for select to authenticated using (auth.uid() = user_id);
create policy "own verification events" on public.verification_events for select to authenticated using (auth.uid() = user_id);
create policy "own device challenges" on public.device_challenges for select to authenticated using (auth.uid() = user_id);
create policy "own demo payments" on public.demo_payments for select to authenticated using (auth.uid() = user_id);

revoke all on public.devices, public.logins, public.verification_events,
  public.device_challenges, public.demo_payments from anon;
grant select on public.devices, public.logins, public.verification_events,
  public.device_challenges, public.demo_payments to authenticated;
revoke insert, update, delete on public.devices, public.logins, public.verification_events,
  public.device_challenges, public.demo_payments from authenticated;

create or replace function public.consume_device_check(
  p_user_id uuid,
  p_event_id uuid,
  p_device_id text,
  p_kind text,
  p_action text,
  p_ip text,
  p_user_agent text,
  p_reasons jsonb,
  p_risk_score numeric,
  p_trust_score numeric,
  p_country text,
  p_keverd_times_seen bigint,
  p_keverd_first_seen timestamptz,
  p_keverd_last_seen timestamptz
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $function$
declare
  v_now timestamptz := pg_catalog.now();
  v_consumed uuid;
  v_device public.devices%rowtype;
  v_device_count integer := 0;
  v_status text;
  v_trusted boolean := false;
  v_step_up boolean := false;
  v_needs_challenge boolean := false;
  v_first_device boolean := false;
  v_challenge_id uuid := null;
  v_history jsonb;
begin
  if p_user_id is null or p_event_id is null or p_device_id is null or
     pg_catalog.btrim(p_device_id) = '' or p_kind is null or p_action is null or
     p_kind not in ('login', 'recheck') or
     p_action not in ('allow', 'soft_challenge', 'hard_challenge', 'block') then
    raise exception 'INVALID_RPC_INPUT';
  end if;

  perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(p_user_id::text, 741103));

  insert into public.verification_events (
    event_id, user_id, device_id, action, kind, keverd_first_seen, keverd_last_seen, keverd_times_seen, consumed_at
  ) values (
    p_event_id, p_user_id, p_device_id, p_action, p_kind, p_keverd_first_seen,
    p_keverd_last_seen, p_keverd_times_seen, v_now
  ) on conflict (event_id) do nothing
  returning event_id into v_consumed;
  if v_consumed is null then
    raise exception 'EVENT_REPLAYED';
  end if;

  if p_action = 'block' then
    insert into public.logins (user_id, device_id, ip, ua, status, action, kind, reasons, created_at)
    values (p_user_id, p_device_id, p_ip, p_user_agent, 'blocked', 'block', p_kind,
      coalesce(p_reasons, '[]'::jsonb), v_now);
    return pg_catalog.jsonb_build_object('blocked', true);
  end if;

  select pg_catalog.count(*) into v_device_count from public.devices d where d.user_id = p_user_id;
  select d.* into v_device from public.devices d
    where d.user_id = p_user_id and d.device_id = p_device_id for update;

  if found then
    if v_device.trust_status = 'trusted' and p_action = 'allow' then
      v_status := 'returning';
      v_trusted := true;
      update public.devices d set
        last_seen = v_now,
        logins = d.logins + case when p_kind = 'login' then 1 else 0 end
      where d.user_id = p_user_id and d.device_id = p_device_id
      returning * into v_device;
    elsif v_device.trust_status = 'trusted' then
      v_status := 'verification_required';
      v_trusted := false;
      v_step_up := true;
      v_needs_challenge := true;
      update public.devices d set
        last_seen = v_now,
        logins = d.logins + case when p_kind = 'login' then 1 else 0 end
      where d.user_id = p_user_id and d.device_id = p_device_id
      returning * into v_device;
    else
      -- Pending devices, including rechecks with an allow verdict, never self-promote.
      v_status := 'verification_required';
      v_trusted := false;
      v_step_up := true;
      v_needs_challenge := true;
      v_first_device := v_device_count = 1 and v_device.verified_at is null;
      update public.devices d set
        last_seen = v_now,
        logins = d.logins + case when p_kind = 'login' then 1 else 0 end
      where d.user_id = p_user_id and d.device_id = p_device_id
      returning * into v_device;
    end if;
  else
    if v_device_count = 0 and p_action = 'allow' then
      v_status := 'first_login';
      v_trusted := true;
      insert into public.devices (user_id, device_id, first_seen, last_seen, logins, trust_status, verified_at)
      values (p_user_id, p_device_id, v_now, v_now,
        case when p_kind = 'login' then 1 else 0 end, 'trusted', v_now)
      returning * into v_device;
    else
      v_status := case when v_device_count = 0 then 'verification_required' else 'new_device' end;
      v_trusted := false;
      v_step_up := true;
      v_needs_challenge := true;
      v_first_device := v_device_count = 0;
      insert into public.devices (user_id, device_id, first_seen, last_seen, logins, trust_status, verified_at)
      values (p_user_id, p_device_id, v_now, v_now,
        case when p_kind = 'login' then 1 else 0 end, 'pending', null)
      returning * into v_device;
    end if;
  end if;

  if v_needs_challenge then
    insert into public.device_challenges (
      user_id, device_id, kind, action, first_device, ip, reasons, risk_score,
      trust_score, country, keverd_times_seen, created_at, expires_at
    ) values (
      p_user_id, p_device_id, p_kind, p_action, v_first_device, p_ip,
      coalesce(p_reasons, '[]'::jsonb), p_risk_score, p_trust_score,
      p_country, p_keverd_times_seen, v_now, v_now + interval '10 minutes'
    ) returning id into v_challenge_id;
  end if;

  insert into public.logins (
    user_id, device_id, ip, ua, status, action, kind, reasons, challenge_id, created_at
  ) values (
    p_user_id, p_device_id, p_ip, p_user_agent, v_status, p_action, p_kind,
    coalesce(p_reasons, '[]'::jsonb), v_challenge_id, v_now
  );

  select coalesce(pg_catalog.jsonb_agg(
    pg_catalog.jsonb_build_object(
      'created_at', h.created_at, 'device_id', h.device_id, 'ip', h.ip,
      'status', h.status, 'action', h.action, 'kind', h.kind
    ) order by h.created_at desc, h.id desc), '[]'::jsonb)
  into v_history
  from (
    select l.id, l.created_at, l.device_id, l.ip, l.status, l.action, l.kind
    from public.logins l where l.user_id = p_user_id
    order by l.created_at desc, l.id desc limit 10
  ) h;

  return pg_catalog.jsonb_build_object(
    'status', v_status,
    'device_id', p_device_id,
    'ip', p_ip,
    'action', p_action,
    'reasons', coalesce(p_reasons, '[]'::jsonb),
    'risk_score', p_risk_score,
    'trust_score', p_trust_score,
    'country', p_country,
    'keverd_times_seen', p_keverd_times_seen,
    'first_seen', v_device.first_seen,
    'last_seen', v_device.last_seen,
    'logins', v_device.logins,
    'trusted', v_trusted,
    'step_up', v_step_up,
    'challenge_id', v_challenge_id,
    'history', v_history
  );
end
$function$;

create or replace function public.confirm_device_challenge(
  p_user_id uuid,
  p_challenge_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $function$
declare
  v_now timestamptz := pg_catalog.now();
  v_challenge public.device_challenges%rowtype;
  v_device public.devices%rowtype;
  v_status text;
  v_history jsonb;
begin
  perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(p_user_id::text, 741103));

  select c.* into v_challenge from public.device_challenges c
    where c.id = p_challenge_id and c.user_id = p_user_id for update;
  if not found then
    return pg_catalog.jsonb_build_object('error_code', 'CHALLENGE_NOT_FOUND');
  end if;
  if v_challenge.consumed_at is not null then
    return pg_catalog.jsonb_build_object('error_code', 'CHALLENGE_CONSUMED');
  end if;
  if v_challenge.expires_at <= v_now then
    return pg_catalog.jsonb_build_object('error_code', 'CHALLENGE_EXPIRED');
  end if;

  select d.* into v_device from public.devices d
    where d.user_id = p_user_id and d.device_id = v_challenge.device_id for update;
  if not found then
    raise exception 'CHALLENGE_DEVICE_MISSING';
  end if;

  v_status := case when v_challenge.first_device then 'first_login' else 'returning' end;
  update public.devices d set
    trust_status = 'trusted',
    verified_at = coalesce(d.verified_at, v_now),
    last_seen = v_now
  where d.user_id = p_user_id and d.device_id = v_challenge.device_id
  returning * into v_device;

  update public.device_challenges c set consumed_at = v_now where c.id = v_challenge.id;
  update public.logins l set
    status = v_status,
    confirmed_at = v_now
  where l.challenge_id = v_challenge.id and l.user_id = p_user_id;

  select coalesce(pg_catalog.jsonb_agg(
    pg_catalog.jsonb_build_object(
      'created_at', h.created_at, 'device_id', h.device_id, 'ip', h.ip,
      'status', h.status, 'action', h.action, 'kind', h.kind
    ) order by h.created_at desc, h.id desc), '[]'::jsonb)
  into v_history
  from (
    select l.id, l.created_at, l.device_id, l.ip, l.status, l.action, l.kind
    from public.logins l where l.user_id = p_user_id
    order by l.created_at desc, l.id desc limit 10
  ) h;

  return pg_catalog.jsonb_build_object(
    'status', v_status,
    'device_id', v_device.device_id,
    'ip', v_challenge.ip,
    'action', 'allow',
    'reasons', v_challenge.reasons,
    'risk_score', v_challenge.risk_score,
    'trust_score', v_challenge.trust_score,
    'country', v_challenge.country,
    'keverd_times_seen', v_challenge.keverd_times_seen,
    'first_seen', v_device.first_seen,
    'last_seen', v_device.last_seen,
    'logins', v_device.logins,
    'trusted', true,
    'step_up', false,
    'challenge_id', null,
    'history', v_history
  );
end
$function$;

create or replace function public.consume_demo_payment(
  p_user_id uuid,
  p_event_id uuid,
  p_amount_cents integer,
  p_device_id text,
  p_action text,
  p_ip text,
  p_reasons jsonb,
  p_risk_score numeric,
  p_trust_score numeric,
  p_country text,
  p_keverd_times_seen bigint,
  p_keverd_first_seen timestamptz,
  p_keverd_last_seen timestamptz
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $function$
declare
  v_now timestamptz := pg_catalog.now();
  v_consumed uuid;
  v_device public.devices%rowtype;
  v_reference text := null;
begin
  if p_user_id is null or p_event_id is null or p_device_id is null or
     pg_catalog.btrim(p_device_id) = '' or p_amount_cents is null or p_action is null or
     p_amount_cents not between 100 and 10000 or
     p_action not in ('allow', 'soft_challenge', 'hard_challenge', 'block') then
    raise exception 'INVALID_RPC_INPUT';
  end if;

  perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(p_user_id::text, 741103));

  insert into public.verification_events (
    event_id, user_id, device_id, action, kind, keverd_first_seen, keverd_last_seen, keverd_times_seen, consumed_at
  ) values (
    p_event_id, p_user_id, p_device_id, p_action, 'payment', p_keverd_first_seen,
    p_keverd_last_seen, p_keverd_times_seen, v_now
  ) on conflict (event_id) do nothing
  returning event_id into v_consumed;
  if v_consumed is null then
    raise exception 'EVENT_REPLAYED';
  end if;

  select d.* into v_device from public.devices d
    where d.user_id = p_user_id and d.device_id = p_device_id for update;

  if found and v_device.trust_status = 'trusted' and p_action = 'allow' then
    v_reference := pg_catalog.gen_random_uuid()::text;
    insert into public.demo_payments (
      user_id, event_id, device_id, amount_cents, reference, status, action, reasons, ip, created_at
    ) values (
      p_user_id, p_event_id, p_device_id, p_amount_cents, v_reference, 'succeeded',
      p_action, coalesce(p_reasons, '[]'::jsonb), p_ip, v_now
    );
    return pg_catalog.jsonb_build_object(
      'ok', true, 'reference', v_reference, 'amount_cents', p_amount_cents,
      'device_id', p_device_id, 'created_at', v_now
    );
  end if;

  -- Denials commit an audit row but never create a device, reference, or transfer.
  insert into public.demo_payments (
    user_id, event_id, device_id, amount_cents, reference, status, action, reasons, ip, created_at
  ) values (
    p_user_id, p_event_id, p_device_id, p_amount_cents, null, 'denied',
    p_action, coalesce(p_reasons, '[]'::jsonb), p_ip, v_now
  );
  return pg_catalog.jsonb_build_object('ok', false);
end
$function$;

revoke all on function public.consume_device_check(uuid, uuid, text, text, text, text, text, jsonb, numeric, numeric, text, bigint, timestamptz, timestamptz) from public, anon, authenticated;
revoke all on function public.confirm_device_challenge(uuid, uuid) from public, anon, authenticated;
revoke all on function public.consume_demo_payment(uuid, uuid, integer, text, text, text, jsonb, numeric, numeric, text, bigint, timestamptz, timestamptz) from public, anon, authenticated;
grant execute on function public.consume_device_check(uuid, uuid, text, text, text, text, text, jsonb, numeric, numeric, text, bigint, timestamptz, timestamptz) to service_role;
grant execute on function public.confirm_device_challenge(uuid, uuid) to service_role;
grant execute on function public.consume_demo_payment(uuid, uuid, integer, text, text, text, jsonb, numeric, numeric, text, bigint, timestamptz, timestamptz) to service_role;
