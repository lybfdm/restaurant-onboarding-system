// Helpers for building a deterministic dataset. A fixture module exports
// `default function build(b)` and receives one builder from createBuilder().

const FIRST = ['Ava', 'Ben', 'Chloe', 'Dan', 'Elena', 'Farid', 'Grace', 'Hugo', 'Iris', 'Jonah', 'Kira', 'Liam', 'Maya', 'Noah', 'Omar', 'Priya', 'Quinn', 'Rosa', 'Sam', 'Tara'];
const LAST = ['Nguyen', 'Carter', 'Zhang', 'Reyes', 'Kowalski', 'Haddad', 'Okafor', 'Lindqvist', 'Moreau', 'Takeda', 'Mensah', 'Ferraro', 'Aziz', 'Duarte', 'Harper', 'Silva', 'Novak', 'Park', 'Bauer', 'Costa'];
const ADJ = ['Golden', 'Jade', 'Lucky', 'Red', 'Silver', 'Old Town', 'Little', 'Happy', 'Bamboo', 'Lotus', 'Maple', 'Harbor', 'Pearl', 'Copper', 'Sunrise', 'Blue', 'Twin', 'Corner', 'North', 'Garden'];
const NOUN = ['Lantern', 'Dragon', 'Palace', 'House', 'Kitchen', 'Table', 'Bowl', 'Wok', 'Spoon', 'Bridge', 'Moon', 'Pot', 'Leaf', 'Crane', 'Gate'];
const KIND = ['Noodles', 'Dumplings', 'Ramen', 'Hot Pot', 'BBQ', 'Tea House', 'Bistro', 'Sushi', 'Pho', 'Bakery', 'Cafe', 'Grill', 'Boba', 'Kitchen'];
const CITIES = ['Chicago', 'Houston', 'Seattle', 'Boston', 'Austin', 'Denver', 'Atlanta', 'Phoenix', 'Portland', 'Dallas', 'Toronto', 'Vancouver'];
const NOISE = ['Send welcome email', 'Call log', 'Follow up with owner', 'Menu review', 'Collect menu photos', 'Confirm business hours', 'Internal note'];

export const PRODUCTS = {
  posStarter: 'POS Starter',
  posGrowth: 'POS Growth',
  ooMonthly: 'Online Ordering Monthly',
  ooAnnual: 'Online Ordering Annually',
  brandedApp: 'Branded App',
  kiosk: 'Kiosk',
  loyalty: 'Loyalty',
};

export const SUBJECTS = {
  equipment: 'Order Equipment',
  equipment3pl: 'Order Equipment - 3PL',
  kickoff: 'Conduct Kickoff Meeting',
  onlineOrdering: 'Set Up Online Ordering',
};

const DAY_MS = 86_400_000;

function hash(text) {
  let h = 2166136261;
  for (const ch of String(text)) h = Math.imul(h ^ ch.codePointAt(0), 16777619);
  return h >>> 0;
}

function mulberry32(seed) {
  let a = seed;
  return () => {
    a = (a + 0x6d2b79f5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

const chicagoDay = new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Chicago', year: 'numeric', month: '2-digit', day: '2-digit' });

export function chicagoDateOf(instant) {
  return chicagoDay.format(new Date(instant));
}

export function addDays(isoDate, days) {
  const t = Date.parse(`${isoDate}T00:00:00Z`) + days * DAY_MS;
  return new Date(t).toISOString().slice(0, 10);
}

export function createBuilder({ seed, now }) {
  const rng = mulberry32(hash(seed));
  const nowMs = new Date(now).getTime();
  const counters = {};
  const data = { users: [], queues: [], accounts: [], deals: [], cases: [], tasks: [] };
  let caseNumber = 100_100;
  let restaurantId = 10_000 + Math.floor(rng() * 5_000);
  let contactNo = 0;

  const int = (min, max) => min + Math.floor(rng() * (max - min + 1));
  const pick = (list) => list[Math.floor(rng() * list.length)];
  const chance = (p) => rng() < p;
  const id = (prefix) => {
    counters[prefix] = (counters[prefix] ?? 0) + 1;
    return `${prefix}_${String(counters[prefix]).padStart(4, '0')}`;
  };
  const isoDaysAgo = (days, minutes = 0) => new Date(nowMs - days * DAY_MS - minutes * 60_000).toISOString();
  const todayChicago = chicagoDateOf(nowMs);
  const chicagoDate = (offsetDays = 0) => addDays(todayChicago, offsetDays);
  const restaurantName = () => `${pick(ADJ)} ${pick(NOUN)} ${pick(KIND)}`;

  const b = {
    rng, int, pick, chance, id, isoDaysAgo, chicagoDate, restaurantName,
    now: new Date(nowMs).toISOString(),
    today: todayChicago,
    PRODUCTS, SUBJECTS, NOISE, CITIES,

    user({ name, email, active = true } = {}) {
      const first = name ? name.split(' ')[0] : FIRST[data.users.length % FIRST.length];
      const last = name ? name.split(' ').slice(1).join(' ') : LAST[(data.users.length * 7) % LAST.length];
      const user = {
        id: id('usr'),
        name: name ?? `${first} ${last}`,
        email: email ?? `${first}.${last}@onboarding-desk.test`.toLowerCase(),
        active,
      };
      data.users.push(user);
      return user;
    },

    queue({ name = 'Onboarding Queue' } = {}) {
      const queue = { id: id('que'), name };
      data.queues.push(queue);
      return queue;
    },

    contact({ name, email, phone, role = 'contract' } = {}) {
      contactNo += 1;
      const n = String(contactNo).padStart(4, '0');
      return {
        id: id('con'),
        name: name ?? `${pick(FIRST)} ${pick(LAST)}`,
        email: email === undefined ? `owner.${n}@restaurants.invalid` : email,
        phone: phone === undefined ? `+1 555 01${n.slice(-2)}` : phone,
        role,
      };
    },

    account({ name, restaurantId: rid, city, contacts } = {}) {
      restaurantId += int(1, 9);
      const account = {
        id: id('acc'),
        name: name ?? restaurantName(),
        restaurantId: rid === undefined ? String(restaurantId) : rid,
        city: city ?? pick(CITIES),
        contacts: contacts ?? [b.contact()],
      };
      data.accounts.push(account);
      return account;
    },

    deal({ account, taxRate = '8.875', products = [PRODUCTS.posStarter], fault } = {}) {
      const deal = {
        id: id('dea'),
        accountId: account.id,
        name: `${account.name} - New Restaurant`,
        taxRate,
        lineItems: products.map((product) => ({ product, quantity: 1 })),
      };
      if (fault) deal.fault = fault;
      data.deals.push(deal);
      return deal;
    },

    case({ account, deal = null, owner, status = 'In Progress', closed = false, createdDaysAgo = int(1, 60), modifiedBy } = {}) {
      caseNumber += int(1, 17);
      const createdAt = isoDaysAgo(createdDaysAgo, int(0, 600));
      const kase = {
        id: id('cas'),
        number: String(caseNumber).padStart(8, '0'),
        accountId: account.id,
        dealId: deal ? deal.id : null,
        ownerId: owner.id,
        status: closed ? 'Activated' : status,
        isClosed: closed,
        createdAt,
        lastModifiedById: (modifiedBy ?? pick(data.users)).id,
        lastModifiedAt: createdAt,
      };
      data.cases.push(kase);
      return kase;
    },

    task({ kase, subject, status = 'Not Started', dueDate = null, createdDaysAgo, createdMinutesAgo = 0, completedDaysAgo, fault, modifiedBy } = {}) {
      const caseAge = (Date.parse(b.now) - Date.parse(kase.createdAt)) / DAY_MS;
      const age = createdDaysAgo ?? Math.max(0, caseAge - rng() * caseAge);
      const createdAt = isoDaysAgo(age, createdMinutesAgo);
      const completedAt = status === 'Completed' ? isoDaysAgo(completedDaysAgo ?? Math.max(0, age - 1)) : null;
      const task = {
        id: id('tsk'),
        caseId: kase.id,
        subject,
        status,
        dueDate,
        createdAt,
        completedAt,
        lastModifiedById: (modifiedBy ?? pick(data.users)).id,
        lastModifiedAt: completedAt ?? createdAt,
      };
      if (fault) task.fault = fault;
      data.tasks.push(task);
      return task;
    },

    noiseTasks(kase, count) {
      const list = [];
      for (let i = 0; i < count; i += 1) {
        list.push(b.task({ kase, subject: pick(NOISE), status: pick(['Completed', 'Completed', 'Not Started']) }));
      }
      return list;
    },

    dataset() {
      return structuredClone(data);
    },
  };
  return b;
}
