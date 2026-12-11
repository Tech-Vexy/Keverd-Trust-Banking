-- Provision a clearly simulated USD account for every Supabase Auth user.
-- Transfers remain demo-only: they update this ledger and never reach a bank rail.

create sequence if not exists public.demo_account_number_seq start with 10000000;

create table if not exists public.demo_accounts (
  user_id uuid primary key references auth.users on delete cascade,
  account_number text not null unique default (
    '4080' || pg_catalog.lpad(pg_catalog.nextval('public.demo_account_number_seq'::regclass)::text, 8, '0')
  ),
  currency text not null default 'USD',
  balance_cents bigint not null default 1248000 check (balance_cents >= 0),
  opened_at timestamptz not null default pg_catalog.now()
);

alter table public.demo_payments add column if not exists recipient text;
update public.demo_payments set recipient = 'Amara Njeri' where recipient is null;
alter table public.demo_payments alter column recipient set default 'Amara Njeri';
alter table public.demo_payments alter column recipient set not null;

create or replace function public.provision_demo_account()
returns trigger
language plpgsql
security definer
set search_path = ''
as $function$
begin
  insert into public.demo_accounts (user_id)
  values (new.id)
  on conflict (user_id) do nothing;
  return new;
end
$function$;

revoke all on function public.provision_demo_account() from public, anon, authenticated;
drop trigger if exists provision_demo_account_after_signup on auth.users;
create trigger provision_demo_account_after_signup
  after insert on auth.users
  for each row execute function public.provision_demo_account();

-- Backfill existing auth users and account for any demo transfers already recorded.
insert into public.demo_accounts (user_id, balance_cents)
select u.id, greatest(0, 1248000 - coalesce(sum(p.amount_cents) filter (where p.status = 'succeeded'), 0))
from auth.users u
left join public.demo_payments p on p.user_id = u.id
group by u.id
on conflict (user_id) do nothing;

alter table public.demo_accounts enable row level security;
drop policy if exists "own demo account" on public.demo_accounts;
create policy "own demo account" on public.demo_accounts for select to authenticated using (auth.uid() = user_id);
revoke all on public.demo_accounts from anon;
grant select on public.demo_accounts to authenticated;
revoke insert, update, delete on public.demo_accounts from authenticated;

create or replace function public.get_demo_account(p_user_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $function$
declare
  v_account public.demo_accounts%rowtype;
  v_transactions jsonb;
begin
  if p_user_id is null then raise exception 'INVALID_RPC_INPUT'; end if;

  insert into public.demo_accounts (user_id) values (p_user_id) on conflict (user_id) do nothing;
  select a.* into v_account from public.demo_accounts a where a.user_id = p_user_id;

  select coalesce(pg_catalog.jsonb_agg(
    pg_catalog.jsonb_build_object(
      'reference', t.reference,
      'recipient', t.recipient,
      'amount_cents', t.amount_cents,
      'status', t.status,
      'created_at', t.created_at
    ) order by t.created_at desc, t.id desc
  ), '[]'::jsonb)
  into v_transactions
  from (
    select p.id, p.reference, p.recipient, p.amount_cents, p.status, p.created_at
    from public.demo_payments p
    where p.user_id = p_user_id and p.status = 'succeeded'
    order by p.created_at desc, p.id desc
    limit 10
  ) t;

  return pg_catalog.jsonb_build_object(
    'account_number', v_account.account_number,
    'currency', v_account.currency,
    'balance_cents', v_account.balance_cents,
    'opened_at', v_account.opened_at,
    'transactions', v_transactions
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
  p_keverd_last_seen timestamptz,
  p_recipient text default 'Amara Njeri'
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
  v_account public.demo_accounts%rowtype;
  v_reference text := null;
begin
  if p_user_id is null or p_event_id is null or p_device_id is null or
     pg_catalog.btrim(p_device_id) = '' or p_amount_cents is null or p_action is null or
     p_amount_cents not between 100 and 10000 or p_action not in ('allow', 'soft_challenge', 'hard_challenge', 'block') or
     p_recipient is null or pg_catalog.length(pg_catalog.btrim(p_recipient)) not between 1 and 100 then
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
  if v_consumed is null then raise exception 'EVENT_REPLAYED'; end if;

  select d.* into v_device from public.devices d
    where d.user_id = p_user_id and d.device_id = p_device_id for update;

  if found and v_device.trust_status = 'trusted' and p_action = 'allow' then
    insert into public.demo_accounts (user_id) values (p_user_id) on conflict (user_id) do nothing;
    select a.* into v_account from public.demo_accounts a where a.user_id = p_user_id for update;

    if v_account.balance_cents >= p_amount_cents then
      v_reference := pg_catalog.gen_random_uuid()::text;
      update public.demo_accounts set balance_cents = balance_cents - p_amount_cents
        where user_id = p_user_id returning * into v_account;
      insert into public.demo_payments (
        user_id, event_id, device_id, amount_cents, reference, recipient, status, action, reasons, ip, created_at
      ) values (
        p_user_id, p_event_id, p_device_id, p_amount_cents, v_reference, pg_catalog.btrim(p_recipient),
        'succeeded', p_action, coalesce(p_reasons, '[]'::jsonb), p_ip, v_now
      );
      return pg_catalog.jsonb_build_object(
        'ok', true, 'reference', v_reference, 'amount_cents', p_amount_cents,
        'recipient', pg_catalog.btrim(p_recipient), 'balance_cents', v_account.balance_cents,
        'device_id', p_device_id, 'created_at', v_now
      );
    end if;

    insert into public.demo_payments (
      user_id, event_id, device_id, amount_cents, reference, recipient, status, action, reasons, ip, created_at
    ) values (
      p_user_id, p_event_id, p_device_id, p_amount_cents, null, pg_catalog.btrim(p_recipient),
      'denied', p_action, coalesce(p_reasons, '[]'::jsonb), p_ip, v_now
    );
    return pg_catalog.jsonb_build_object('ok', false, 'reason', 'INSUFFICIENT_FUNDS', 'balance_cents', v_account.balance_cents);
  end if;

  -- Denials commit an audit row but never debit an account or create a reference.
  insert into public.demo_payments (
    user_id, event_id, device_id, amount_cents, reference, recipient, status, action, reasons, ip, created_at
  ) values (
    p_user_id, p_event_id, p_device_id, p_amount_cents, null, pg_catalog.btrim(p_recipient),
    'denied', p_action, coalesce(p_reasons, '[]'::jsonb), p_ip, v_now
  );
  return pg_catalog.jsonb_build_object('ok', false, 'reason', 'DEVICE_NOT_TRUSTED');
end
$function$;

-- Remove the prior RPC signature so there is one unambiguous transfer entry point.
drop function if exists public.consume_demo_payment(uuid, uuid, integer, text, text, text, jsonb, numeric, numeric, text, bigint, timestamptz, timestamptz);
revoke all on function public.get_demo_account(uuid) from public, anon, authenticated;
revoke all on function public.consume_demo_payment(uuid, uuid, integer, text, text, text, jsonb, numeric, numeric, text, bigint, timestamptz, timestamptz, text) from public, anon, authenticated;
grant execute on function public.get_demo_account(uuid) to service_role;
grant execute on function public.consume_demo_payment(uuid, uuid, integer, text, text, text, jsonb, numeric, numeric, text, bigint, timestamptz, timestamptz, text) to service_role;
