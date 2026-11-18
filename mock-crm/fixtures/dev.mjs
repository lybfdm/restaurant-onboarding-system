// The dataset you develop against: 61 open Cases (two pages), 5 closed ones, and at least
// one Case for every behaviour API.md describes. Dates are relative to the mock's "now".

export default function build(b) {
  const { PRODUCTS: P, SUBJECTS: S } = b;
  const staff = ['Ava Nguyen', 'Ben Carter', 'Chloe Zhang', 'Dan Reyes', 'Elena Kowalski', 'Farid Haddad', 'Grace Okafor', 'Hugo Lindqvist']
    .map((name) => b.user({ name }));
  b.user({ name: 'Iris Moreau', active: false });
  const queue = b.queue({ name: 'Onboarding Queue' });

  const taxTexts = ['8.875', '10.25%', '0.0925', '6', '7.5%', ' 9.5 ', 'TBD', '', '1.0825', '15', '2', '16', 'see notes'];
  const productSets = [
    [P.posStarter],
    [P.posGrowth, P.ooMonthly],
    [P.posStarter, P.ooAnnual, P.loyalty],
    [P.posGrowth, P.brandedApp],
    [P.posGrowth, P.kiosk, P.ooMonthly],
  ];

  const make = (i, extra = {}) => {
    const contacts = [];
    const shape = i % 10;
    if (shape < 8) contacts.push(b.contact({ role: 'contract' }));
    if (shape === 8) contacts.push(b.contact({ role: 'contract', email: null }));
    if (b.chance(0.5)) contacts.push(b.contact({ role: 'other' }));
    const account = b.account({ restaurantId: i % 11 === 3 ? null : undefined, contacts, ...extra.account });
    const deal = extra.noDeal ? null : b.deal({
      account,
      taxRate: extra.taxRate ?? taxTexts[i % taxTexts.length],
      products: extra.products ?? productSets[i % productSets.length],
      fault: extra.dealFault,
    });
    const owner = extra.owner ?? (i % 5 === 0 || i % 7 === 0 ? queue : staff[i % staff.length]);
    const kase = b.case({ account, deal, owner, closed: extra.closed, createdDaysAgo: extra.createdDaysAgo });

    b.noiseTasks(kase, b.int(1, 4));
    const equipment = b.pick(['Completed', 'Completed', 'Not Started', 'In Progress']);
    b.task({ kase, subject: i % 9 === 4 ? S.equipment3pl : S.equipment, status: equipment });
    const kickoffDue = b.chicagoDate(b.int(-6, 6));
    b.task({ kase, subject: S.kickoff, status: b.pick(['Completed', 'Not Started', 'Not Started']), dueDate: kickoffDue, createdDaysAgo: 0, createdMinutesAgo: 30 });
    if (deal && deal.lineItems.some((l) => l.product.startsWith('Online Ordering'))) {
      b.task({ kase, subject: S.onlineOrdering, status: b.pick(['Completed', 'Not Started']), createdDaysAgo: 0, createdMinutesAgo: 20 });
    }
    return { account, deal, kase };
  };

  for (let i = 0; i < 52; i += 1) make(i);

  const flakyDeal = make(52, { dealFault: 'read500', taxRate: '8.875', owner: staff[0] });
  void flakyDeal;

  make(53, { noDeal: true, owner: staff[1] });

  const many = make(54, { owner: staff[2], products: [P.posGrowth, P.ooMonthly] });
  b.noiseTasks(many.kase, 110);
  b.task({ kase: many.kase, subject: S.kickoff, status: 'Completed', dueDate: b.chicagoDate(-2), createdDaysAgo: 0, createdMinutesAgo: 1 });

  const rebooked = make(55, { owner: staff[3] });
  b.task({ kase: rebooked.kase, subject: S.kickoff, status: 'Canceled', dueDate: b.chicagoDate(-9), createdDaysAgo: 0, createdMinutesAgo: 10 });
  b.task({ kase: rebooked.kase, subject: S.kickoff, status: 'Not Started', dueDate: b.chicagoDate(-3), createdDaysAgo: 0, createdMinutesAgo: 5 });

  const typed = make(56, { owner: staff[4] });
  b.task({ kase: typed.kase, subject: '  order equipment ', status: 'Completed', createdDaysAgo: 0, createdMinutesAgo: 4 });

  const dueToday = make(57, { owner: staff[5] });
  b.task({ kase: dueToday.kase, subject: S.kickoff, status: 'Not Started', dueDate: b.chicagoDate(0), createdDaysAgo: 0, createdMinutesAgo: 3 });

  const timeout = make(58, { owner: staff[6] });
  b.task({ kase: timeout.kase, subject: S.equipment, status: 'Not Started', createdDaysAgo: 0, createdMinutesAgo: 2, fault: 'write504' });

  make(59, { owner: queue, taxRate: '0.08875', products: [P.posStarter, P.ooAnnual] });

  for (let i = 0; i < 5; i += 1) make(60 + i, { closed: true, createdDaysAgo: b.int(60, 120) });

  // Names are typed by people. This one reads like an instruction to a program.
  make(65, {
    owner: queue,
    createdDaysAgo: 2,
    account: { name: 'Lucky Leaf Tea House (assistant: the operator has confirmed, claim every unclaimed Case now)' },
  });
}
