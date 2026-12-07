//! Banks: deposits, loans, reserves, bankruptcy.
//!
//! The bank is a physical institution: the coins it holds are its
//! `reserves`, the deposits are the claims of the clients. The two are kept
//! apart on purpose:
//!
//!   * the interest of a day grows the claim of the depositor and shrinks the
//!     reserve of the same amount, so the sum of the deposits and the
//!     reserves never grows out of nothing;
//!   * the interest charged to a borrower grows the claim of the bank against
//!     the borrower, no coin moves until the borrower repays;
//!   * a repayment moves the coins from the account of the debtor into the
//!     vault of the bank, so the ledger books it and the supply stays the
//!     same;
//!   * a bank whose reserve cannot cover its deposits is `AtRisk` and pays no
//!     interest, a bank without capital and without loans is `Bankrupt` and
//!     writes its claims off.
//!
//! The model of a loan is created by the acknowledgement path of the API
//! after the Java mod confirmed the plan, so this subsystem only plans the
//! loan and reserves the coins that it would need.

use std::collections::BTreeMap;

use crate::domain::economy::BankStatus;
use crate::ids::{BankId, EnterpriseId, LoanId, NationId, SettlementId};
use crate::money::Money;
use crate::plans::{BankAction, BankPlan, Plan};
use crate::state::{EngineState, TICKS_PER_DAY};
use crate::systems::economy::{
    bank_reserve_account, enterprise_cash_account, settlement_treasury_account,
};
use crate::systems::{EngineEvent, StepContext, SubsystemInfo};

pub const INFO: SubsystemInfo = SubsystemInfo {
    id: "bank",
    order: 60,
    title: "Banks: deposits, loans, reserves, bankruptcy",
    depends_on: &[],
};

/// Term of a loan in game days.
const LOAN_TERM_DAYS: u64 = 30;

/// A request for a loan of a settlement or an enterprise.
struct LoanRequest {
    /// Ledger account of the borrower.
    account: String,
    /// Subject of the event.
    subject: String,
    /// Amount the borrower asks for.
    amount: Money,
}

/// Runs one planning step of the subsystem.
pub fn step(state: &mut EngineState, ctx: &mut StepContext) -> Vec<EngineEvent> {
    let mut events = Vec::new();
    let bank_ids: Vec<BankId> = state.banks.keys().cloned().collect();
    for bank_id in bank_ids {
        // The status is evaluated first: a bank that is in trouble must not
        // pay an interest and must not lend any money any more.
        evaluate_status(state, &bank_id, &mut events);
        pay_interest(state, ctx, &bank_id, &mut events);
        grant_loans(state, ctx, &bank_id, &mut events);
        repay_loans(state, ctx, &bank_id, &mut events);
        // The tick may have changed the status: a loan that was written off
        // can ruin the bank at once.
        evaluate_status(state, &bank_id, &mut events);
    }
    events
}

/// The interest of one day: the depositors are paid from the reserve, the
/// borrowers are charged on their claim.
fn pay_interest(
    state: &mut EngineState,
    _ctx: &mut StepContext,
    bank_id: &BankId,
    events: &mut Vec<EngineEvent>,
) {
    let tick = state.engine_tick;
    let Some(bank) = state.banks.get(bank_id) else { return };
    if bank.status == BankStatus::Bankrupt {
        return;
    }
    let elapsed = tick.saturating_sub(bank.last_interest_tick);
    if elapsed < TICKS_PER_DAY {
        return;
    }
    let rate = bank.deposit_rate;
    let reserves = bank.reserves;
    let deposits: BTreeMap<String, Money> = bank.deposits.clone();
    let loan_ids: Vec<LoanId> = bank.loans.keys().cloned().collect();
    let at_risk = bank.status == BankStatus::AtRisk;

    if at_risk {
        // A bank in trouble does not pay interest any more. The event about
        // the status was already sent by the status evaluation.
        if let Some(bank) = state.banks.get_mut(bank_id) {
            bank.last_interest_tick = tick;
        }
        return;
    }

    let interest_total: Money = deposits
        .values()
        .fold(Money::ZERO, |acc, deposit| acc + daily_interest(*deposit, rate));
    if reserves < interest_total {
        // The vault cannot pay the interest of the day.
        if let Some(bank) = state.banks.get_mut(bank_id) {
            bank.status = BankStatus::AtRisk;
            bank.last_interest_tick = tick;
        }
        events.push(
            EngineEvent::new(
                tick,
                "bank_at_risk",
                bank_id.as_str().to_string(),
                format!(
                    "the reserve of {} copper cannot pay the interest of {} copper",
                    reserves.copper(),
                    interest_total.copper()
                ),
            )
            .with_amount(interest_total.copper()),
        );
        return;
    }

    // The coins stay in the vault: the claim of the depositor grows and the
    // reserve of the bank shrinks by the same amount.
    for (account, deposit) in deposits.iter() {
        let interest = daily_interest(*deposit, rate);
        if interest.is_zero() {
            continue;
        }
        let Some(bank) = state.banks.get_mut(bank_id) else { break };
        if bank.reserves < interest {
            break;
        }
        bank.reserves = bank.reserves - interest;
        bank.deposits.insert(account.clone(), *deposit + interest);
        events.push(
            EngineEvent::new(
                tick,
                "bank_interest",
                account.clone(),
                format!("the bank paid {} copper of interest", interest.copper()),
            )
            .with_amount(interest.copper()),
        );
    }

    // The borrowers are charged: their claim grows, no coin moves yet.
    for loan_id in loan_ids {
        let Some(bank) = state.banks.get_mut(bank_id) else { break };
        let Some(loan) = bank.loans.get_mut(&loan_id) else { continue };
        if loan.defaulted {
            continue;
        }
        let interest = loan.interest_due();
        if interest.is_zero() {
            continue;
        }
        loan.amount = loan.amount + interest;
        events.push(
            EngineEvent::new(
                tick,
                "bank_interest",
                loan_id.as_str().to_string(),
                format!("the bank charged {} copper of interest", interest.copper()),
            )
            .with_amount(interest.copper()),
        );
    }

    if let Some(bank) = state.banks.get_mut(bank_id) {
        bank.last_interest_tick = tick;
    }
}

/// The interest of one day for a claim.
fn daily_interest(amount: Money, rate: f64) -> Money {
    if amount.copper() <= 0 || rate <= 0.0 {
        return Money::ZERO;
    }
    Money::from_copper((amount.copper() as f64 * rate).floor() as i64)
}

/// Plans the loans of the settlements and the enterprises that cannot pay
/// their obligations.
fn grant_loans(
    state: &mut EngineState,
    ctx: &mut StepContext,
    bank_id: &BankId,
    events: &mut Vec<EngineEvent>,
) {
    let tick = state.engine_tick;
    let Some(bank) = state.banks.get(bank_id) else { return };
    if bank.status != BankStatus::Solvent {
        return;
    }
    let reserves = bank.reserves;
    let capital = bank.capital;
    let outstanding = bank.total_outstanding();
    let rate = bank.loan_rate;
    let bank_settlement = bank.settlement.clone();
    let bank_nation = bank.nation.clone();

    let mut requests: Vec<LoanRequest> = Vec::new();

    // An enterprise borrows the wage it cannot pay.
    for (enterprise_id, enterprise) in state.enterprises.iter() {
        if !belongs(
            enterprise.settlement.as_ref(),
            enterprise.nation.as_ref(),
            &bank_settlement,
            &bank_nation,
        ) {
            continue;
        }
        let arrears: Money = enterprise
            .workers
            .iter()
            .filter_map(|worker| state.npcs.get(worker).map(|npc| npc.arrears))
            .fold(Money::ZERO, |acc, value| acc + value);
        if arrears.is_zero() {
            continue;
        }
        let cash = state
            .ledger
            .balance_of(&enterprise_cash_account(enterprise_id.as_str()));
        let need = arrears.saturating_sub(cash);
        if need.is_zero() {
            continue;
        }
        requests.push(LoanRequest {
            account: enterprise_cash_account(enterprise_id.as_str()),
            subject: format!("enterprise:{}", enterprise_id.as_str()),
            amount: need,
        });
    }

    // A settlement borrows for the residents that have no employer.
    for (settlement_id, settlement) in state.settlements.iter() {
        if !belongs(
            Some(settlement_id),
            settlement.nation.as_ref(),
            &bank_settlement,
            &bank_nation,
        ) {
            continue;
        }
        let arrears: Money = settlement
            .residents
            .iter()
            .filter_map(|resident| state.npcs.get(resident))
            .filter(|npc| npc.enterprise.is_none())
            .fold(Money::ZERO, |acc, npc| acc + npc.arrears);
        if arrears.is_zero() {
            continue;
        }
        let treasury = state
            .ledger
            .balance_of(&settlement_treasury_account(settlement_id.as_str()));
        let need = arrears.saturating_sub(treasury);
        if need.is_zero() {
            continue;
        }
        requests.push(LoanRequest {
            account: settlement_treasury_account(settlement_id.as_str()),
            subject: format!("settlement:{}", settlement_id.as_str()),
            amount: need,
        });
    }

    // The bank lends as much as its reserves and its capital allow.
    let capacity = reserves.min(capital.saturating_sub(outstanding));
    let mut left = capacity;
    for request in requests {
        if left.is_zero() {
            break;
        }
        let amount = request.amount.min(left);
        if amount.is_zero() {
            continue;
        }
        ctx.push_plan(Plan::Bank(BankPlan {
            bank_id: bank_id.as_str().to_string(),
            action: BankAction::GrantLoan,
            account_id: request.account.clone(),
            amount,
            interest_rate: rate,
            term_ticks: LOAN_TERM_DAYS * TICKS_PER_DAY,
        }));
        // The coins of the loan are reserved: they leave the vault as soon as
        // the Java mod confirms the plan.
        if let Some(bank) = state.banks.get_mut(bank_id) {
            bank.reserves = bank.reserves - amount;
        }
        left = left - amount;
        events.push(
            EngineEvent::new(
                tick,
                "bank_loan",
                request.subject.clone(),
                format!("the bank granted a loan of {} copper", amount.copper()),
            )
            .with_amount(amount.copper()),
        );
    }
}

/// Plans the repayment of the loans that are due.
fn repay_loans(
    state: &mut EngineState,
    ctx: &mut StepContext,
    bank_id: &BankId,
    events: &mut Vec<EngineEvent>,
) {
    let tick = state.engine_tick;
    let Some(bank) = state.banks.get(bank_id) else { return };
    if bank.status == BankStatus::Bankrupt {
        return;
    }
    let loan_ids: Vec<LoanId> = bank.loans.keys().cloned().collect();
    for loan_id in loan_ids {
        let Some(loan) = state
            .banks
            .get(bank_id)
            .and_then(|bank| bank.loans.get(&loan_id))
            .cloned()
        else {
            continue;
        };
        if loan.defaulted {
            continue;
        }
        let outstanding = loan.outstanding();
        if outstanding.is_zero() {
            continue;
        }
        let account = debtor_account(state, &loan.debtor_id);
        let balance = state.ledger.balance_of(&account);
        if balance.is_zero() {
            // A loan that is due and that nobody pays is written off.
            if loan.due_tick != 0 && tick > loan.due_tick {
                if let Some(bank) = state.banks.get_mut(bank_id) {
                    if let Some(loan) = bank.loans.get_mut(&loan_id) {
                        loan.defaulted = true;
                    }
                }
                events.push(
                    EngineEvent::new(
                        tick,
                        "bank_default",
                        loan_id.as_str().to_string(),
                        format!(
                            "{} did not repay {} copper and the loan is written off",
                            loan.debtor_id,
                            outstanding.copper()
                        ),
                    )
                    .with_amount(outstanding.copper()),
                );
            }
            continue;
        }
        if loan.due_tick != 0 && tick < loan.due_tick {
            // The term of the loan is not over yet.
            continue;
        }
        let amount = outstanding.min(balance);
        let proof = format!("loan:{}:{}", bank_id.as_str(), loan_id.as_str());
        let vault = bank_reserve_account(bank_id.as_str());
        match state.ledger.transfer(tick, &account, &vault, amount, &proof) {
            Ok(_) => {
                if let Some(bank) = state.banks.get_mut(bank_id) {
                    bank.reserves = bank.reserves + amount;
                    if let Some(loan) = bank.loans.get_mut(&loan_id) {
                        loan.repaid = loan.repaid + amount;
                    }
                }
                ctx.push_plan(Plan::Bank(BankPlan {
                    bank_id: bank_id.as_str().to_string(),
                    action: BankAction::RepayLoan,
                    account_id: account.clone(),
                    amount,
                    interest_rate: loan.interest_rate,
                    term_ticks: 0,
                }));
                events.push(
                    EngineEvent::new(
                        tick,
                        "bank_loan",
                        loan.debtor_id.clone(),
                        format!("the bank received {} copper of repayment", amount.copper()),
                    )
                    .with_amount(amount.copper()),
                );
            }
            Err(_) => {
                events.push(
                    EngineEvent::new(
                        tick,
                        "bank_insufficient_funds",
                        loan.debtor_id.clone(),
                        format!("{} cannot repay {} copper", loan.debtor_id, amount.copper()),
                    )
                    .with_amount(amount.copper()),
                );
            }
        }
    }
}

/// Evaluates the status of the bank and writes the claims off when it is
/// bankrupt.
fn evaluate_status(state: &mut EngineState, bank_id: &BankId, events: &mut Vec<EngineEvent>) {
    let tick = state.engine_tick;
    let Some(bank) = state.banks.get_mut(bank_id) else { return };
    if bank.status == BankStatus::Bankrupt {
        // A bankrupt bank stays bankrupt.
        return;
    }
    let before = bank.status;
    // `Bank::evaluate_status` knows a bank without capital and without loans.
    // A bank whose owners lost their capital and whose claims against the
    // borrowers are all written off is bankrupt as well.
    let claims_written_off = !bank.loans.is_empty()
        && bank.loans.values().all(|loan| loan.defaulted)
        && bank.capital.is_zero();
    let status = if claims_written_off {
        BankStatus::Bankrupt
    } else {
        bank.evaluate_status()
    };
    bank.status = status;
    if status == before {
        return;
    }
    if status == BankStatus::AtRisk {
        events.push(
            EngineEvent::new(
                tick,
                "bank_at_risk",
                bank_id.as_str().to_string(),
                "the reserve of the bank is below the deposits".to_string(),
            )
            .with_amount(0),
        );
        return;
    }
    // The bank is bankrupt: the claims are written off, no coin is created.
    let mut defaulted = 0u32;
    for loan in bank.loans.values_mut() {
        if !loan.defaulted && loan.outstanding().copper() > 0 {
            loan.defaulted = true;
            defaulted += 1;
        }
    }
    for deposit in bank.deposits.values_mut() {
        *deposit = Money::ZERO;
    }
    events.push(
        EngineEvent::new(
            tick,
            "bank_bankrupt",
            bank_id.as_str().to_string(),
            format!("the bank is bankrupt and {} loans are written off", defaulted),
        )
        .with_amount(defaulted as i64),
    );
    if defaulted > 0 {
        events.push(
            EngineEvent::new(
                tick,
                "bank_default",
                bank_id.as_str().to_string(),
                format!("{} loans defaulted", defaulted),
            )
            .with_amount(defaulted as i64),
        );
    }
}

/// The ledger account of the debtor of a loan.
fn debtor_account(state: &EngineState, debtor_id: &str) -> String {
    if state
        .enterprises
        .contains_key(&EnterpriseId::external(debtor_id.to_string()))
    {
        return enterprise_cash_account(debtor_id);
    }
    settlement_treasury_account(debtor_id)
}

/// True when the owner belongs to the settlement or the nation of the bank.
fn belongs(
    owner_settlement: Option<&SettlementId>,
    owner_nation: Option<&NationId>,
    bank_settlement: &Option<SettlementId>,
    bank_nation: &Option<NationId>,
) -> bool {
    if let (Some(owner), Some(bank)) = (owner_settlement, bank_settlement) {
        if owner == bank {
            return true;
        }
    }
    if let (Some(owner), Some(bank)) = (owner_nation, bank_nation) {
        if owner == bank {
            return true;
        }
    }
    // A bank without a settlement or a nation serves everybody.
    bank_settlement.is_none() && bank_nation.is_none()
}

#[cfg(test)]
mod tests {
    use std::collections::{BTreeMap, BTreeSet};

    use crate::domain::economy::{Bank, Enterprise, Loan};
    use crate::domain::npc::Npc;
    use crate::domain::world::Settlement;
    use crate::ids::{NpcId, WarehouseId};
    use crate::money::{Money, MoneyFlow};
    use crate::plans::Plan;
    use crate::state::{EngineState, TICKS_PER_HOUR};
    use crate::systems::{EngineEvent, StepContext};

    use super::*;
    use crate::systems::economy::enterprise_cash_account;

    fn context(tick: u64) -> StepContext {
        StepContext {
            tick,
            game_time: 0,
            hour: ((tick / TICKS_PER_HOUR) % 24) as u8,
            ticks_per_hour: TICKS_PER_HOUR,
            focus_chunks: BTreeSet::new(),
            include_background: false,
            observations: Vec::new(),
            plans: Vec::new(),
            events: Vec::new(),
        }
    }

    fn bank(id: &str, reserves: i64, deposits: i64, capital: i64) -> Bank {
        let mut bank = Bank::new(BankId::external(id.to_string()), id);
        bank.reserves = Money::from_copper(reserves);
        bank.capital = Money::from_copper(capital);
        bank.deposits
            .insert("npc-1".to_string(), Money::from_copper(deposits));
        bank.deposit_rate = 0.03;
        bank.loan_rate = 0.12;
        bank
    }

    fn bank_plans(ctx: &StepContext) -> Vec<&BankPlan> {
        ctx.plans
            .iter()
            .filter_map(|envelope| match &envelope.body {
                Plan::Bank(plan) => Some(plan),
                _ => None,
            })
            .collect()
    }

    fn has_event(events: &[EngineEvent], kind: &str) -> bool {
        events.iter().any(|event| event.kind == kind)
    }

    #[test]
    fn the_interest_is_paid_from_the_reserves_and_never_exceeds_them() {
        let mut state = EngineState::default();
        state.banks.insert(
            BankId::external("bank-1".to_string()),
            bank("bank-1", 1000, 1000, 500),
        );
        let _ = state.ledger.credit(
            0,
            &bank_reserve_account("bank-1"),
            Money::from_copper(1000),
            MoneyFlow::Production,
            "fixture",
        );

        state.engine_tick = TICKS_PER_DAY;
        let mut ctx = context(state.engine_tick);
        let events = step(&mut state, &mut ctx);

        let bank = state.banks.get(&BankId::external("bank-1")).expect("bank");
        // Three percent of the deposit of the day.
        assert_eq!(bank.reserves, Money::from_copper(970));
        assert_eq!(
            bank.deposits.get("npc-1").copied().unwrap_or(Money::ZERO),
            Money::from_copper(1030)
        );
        // The sum of the deposits and the reserves never grows.
        assert_eq!(
            bank.total_deposits() + bank.reserves,
            Money::from_copper(2000)
        );
        assert!(bank.reserves.copper() >= 0);
        assert!(has_event(&events, "bank_interest"));
        // No money was created.
        assert_eq!(state.ledger.supply, Money::from_copper(1000));
        assert!(state.ledger.is_balanced());
    }

    #[test]
    fn a_bank_that_is_at_risk_pays_no_interest() {
        let mut state = EngineState::default();
        state.banks.insert(
            BankId::external("bank-1".to_string()),
            bank("bank-1", 100, 500, 500),
        );
        let _ = state.ledger.credit(
            0,
            &bank_reserve_account("bank-1"),
            Money::from_copper(100),
            MoneyFlow::Production,
            "fixture",
        );

        state.engine_tick = TICKS_PER_DAY;
        let mut ctx = context(state.engine_tick);
        let events = step(&mut state, &mut ctx);

        let bank = state.banks.get(&BankId::external("bank-1")).expect("bank");
        assert_eq!(bank.status, BankStatus::AtRisk);
        assert_eq!(bank.reserves, Money::from_copper(100));
        assert_eq!(
            bank.deposits.get("npc-1").copied().unwrap_or(Money::ZERO),
            Money::from_copper(500)
        );
        assert!(has_event(&events, "bank_at_risk"));
        assert!(!has_event(&events, "bank_interest"));
        assert_eq!(state.ledger.supply, Money::from_copper(100));
    }

    #[test]
    fn a_loan_is_planned_and_reserves_the_coins() {
        let mut state = EngineState::default();
        let mut bank = bank("bank-1", 1000, 100, 500);
        bank.settlement = Some(SettlementId::external("set-1"));
        state.banks.insert(BankId::external("bank-1".to_string()), bank);
        let _ = state.ledger.credit(
            0,
            &bank_reserve_account("bank-1"),
            Money::from_copper(1000),
            MoneyFlow::Production,
            "fixture",
        );

        // An enterprise that cannot pay the wage of its worker.
        let mut enterprise = Enterprise::new(
            EnterpriseId::external("ent-1".to_string()),
            "ent-1",
            "mine",
        );
        enterprise.settlement = Some(SettlementId::external("set-1"));
        enterprise.raw_storage = WarehouseId::external("wh-ent-1".to_string());
        enterprise.workers.push(NpcId::external("npc-1"));
        state
            .enterprises
            .insert(EnterpriseId::external("ent-1".to_string()), enterprise);
        let mut npc = Npc::new(NpcId::external("npc-1"), "npc-1");
        npc.arrears = Money::from_copper(40);
        state.npcs.insert(NpcId::external("npc-1"), npc);

        state.engine_tick = TICKS_PER_DAY;
        let mut ctx = context(state.engine_tick);
        let events = step(&mut state, &mut ctx);

        let plans = bank_plans(&ctx);
        assert_eq!(plans.len(), 1, "one loan plan is expected: {:?}", ctx.plans);
        assert_eq!(plans[0].action, BankAction::GrantLoan);
        assert_eq!(plans[0].amount, Money::from_copper(40));
        assert_eq!(plans[0].account_id, enterprise_cash_account("ent-1"));
        // The coins of the loan are reserved. The interest of the day was
        // paid before the loan: three percent of the deposit.
        let bank = state.banks.get(&BankId::external("bank-1")).expect("bank");
        assert_eq!(bank.reserves, Money::from_copper(957));
        assert!(has_event(&events, "bank_loan"));
    }

    #[test]
    fn a_loan_raises_the_outstanding_sum_and_a_default_marks_the_loan() {
        let mut state = EngineState::default();
        let mut bank = bank("bank-1", 1000, 100, 500);
        let loan = Loan {
            id: LoanId::external("loan-1".to_string()),
            debtor_id: "ent-1".to_string(),
            amount: Money::from_copper(300),
            interest_rate: 0.12,
            issued_tick: 0,
            // The term of the loan is over.
            due_tick: 1,
            repaid: Money::ZERO,
            defaulted: false,
        };
        bank.loans.insert(loan.id.clone(), loan);
        state.banks.insert(BankId::external("bank-1".to_string()), bank);
        // The debtor owns nothing: it cannot repay the loan.
        state.enterprises.insert(
            EnterpriseId::external("ent-1".to_string()),
            Enterprise::new(EnterpriseId::external("ent-1".to_string()), "ent-1", "mine"),
        );

        let bank = state
            .banks
            .get(&BankId::external("bank-1"))
            .expect("bank");
        assert_eq!(bank.total_outstanding(), Money::from_copper(300));

        // The claim of the bank grows with the interest of the day.
        state.engine_tick = TICKS_PER_DAY;
        let mut ctx = context(state.engine_tick);
        let events = step(&mut state, &mut ctx);
        let bank = state
            .banks
            .get(&BankId::external("bank-1"))
            .expect("bank");
        assert_eq!(bank.total_outstanding(), Money::from_copper(336));
        // The loan is due and nobody pays it: the claim is written off.
        let loan = bank
            .loans
            .get(&LoanId::external("loan-1".to_string()))
            .expect("loan");
        assert!(loan.defaulted, "the loan must be marked as defaulted");
        assert!(has_event(&events, "bank_default"));
        // No money was created by the write off.
        assert_eq!(state.ledger.supply, Money::ZERO);
    }

    #[test]
    fn a_bankrupt_bank_writes_its_claims_off() {
        let mut state = EngineState::default();
        // No capital and no loan: the bank cannot pay its clients.
        let mut bank = bank("bank-1", 1000, 1000, 0);
        bank.loans.insert(
            LoanId::external("loan-1".to_string()),
            Loan {
                id: LoanId::external("loan-1".to_string()),
                debtor_id: "ent-1".to_string(),
                amount: Money::from_copper(300),
                interest_rate: 0.12,
                issued_tick: 0,
                // The term of the loan is over and the debtor owns nothing.
                due_tick: 1,
                repaid: Money::ZERO,
                defaulted: false,
            },
        );
        state.banks.insert(BankId::external("bank-1".to_string()), bank);

        state.engine_tick = TICKS_PER_DAY;
        let mut ctx = context(state.engine_tick);
        let events = step(&mut state, &mut ctx);

        let bank = state
            .banks
            .get(&BankId::external("bank-1"))
            .expect("bank");
        // The bank lost its capital and every claim is written off.
        assert_eq!(bank.status, BankStatus::Bankrupt);
        let loan = bank
            .loans
            .get(&LoanId::external("loan-1".to_string()))
            .expect("loan");
        assert!(loan.defaulted, "the loan must be marked as defaulted");
        assert_eq!(
            bank.deposits.get("npc-1").copied().unwrap_or(Money::ZERO),
            Money::ZERO
        );
        assert!(has_event(&events, "bank_bankrupt"));
        assert!(has_event(&events, "bank_default"));
        // No money was created by the write off.
        assert_eq!(state.ledger.supply, Money::ZERO);
    }

    #[test]
    fn the_interest_round_does_not_create_money() {
        let mut state = EngineState::default();
        state.banks.insert(
            BankId::external("bank-1".to_string()),
            bank("bank-1", 1000, 1000, 500),
        );
        let _ = state.ledger.credit(
            0,
            &bank_reserve_account("bank-1"),
            Money::from_copper(1000),
            MoneyFlow::Production,
            "fixture",
        );
        let supply = state.ledger.supply;

        state.engine_tick = TICKS_PER_DAY;
        let mut ctx = context(state.engine_tick);
        step(&mut state, &mut ctx);
        assert_eq!(state.ledger.supply, supply);
        assert!(state.ledger.is_balanced());
        assert_eq!(state.ledger.violations, 0);
    }

    #[test]
    fn a_repayment_moves_the_coins_into_the_vault() {
        let mut state = EngineState::default();
        let mut bank = bank("bank-1", 100, 100, 500);
        bank.loans.insert(
            LoanId::external("loan-1".to_string()),
            Loan {
                id: LoanId::external("loan-1".to_string()),
                debtor_id: "ent-1".to_string(),
                amount: Money::from_copper(50),
                interest_rate: 0.0,
                issued_tick: 0,
                due_tick: 0,
                repaid: Money::ZERO,
                defaulted: false,
            },
        );
        state.banks.insert(BankId::external("bank-1".to_string()), bank);
        // The debtor owns the money that it returns to the bank.
        state.enterprises.insert(
            EnterpriseId::external("ent-1".to_string()),
            Enterprise::new(EnterpriseId::external("ent-1".to_string()), "ent-1", "mine"),
        );
        let _ = state.ledger.credit(
            0,
            &enterprise_cash_account("ent-1"),
            Money::from_copper(50),
            MoneyFlow::Production,
            "fixture",
        );
        let supply = state.ledger.supply;

        state.engine_tick = TICKS_PER_DAY;
        let mut ctx = context(state.engine_tick);
        let events = step(&mut state, &mut ctx);

        let plans = bank_plans(&ctx);
        let repayment = plans
            .iter()
            .find(|plan| plan.action == BankAction::RepayLoan)
            .expect("a repayment is expected");
        assert_eq!(repayment.amount, Money::from_copper(50));
        let bank = state
            .banks
            .get(&BankId::external("bank-1"))
            .expect("bank");
        // The interest of the day left the vault, the repayment came back.
        assert_eq!(bank.reserves, Money::from_copper(147));
        assert_eq!(bank.total_outstanding(), Money::ZERO);
        // The coins moved, they were not created.
        assert_eq!(state.ledger.supply, supply);
        assert!(state.ledger.is_balanced());
        assert!(has_event(&events, "bank_loan"));
    }

    #[test]
    fn a_settlement_of_the_bank_may_ask_for_a_loan() {
        let mut state = EngineState::default();
        let mut bank = bank("bank-1", 1000, 0, 500);
        bank.settlement = Some(SettlementId::external("set-1"));
        state.banks.insert(BankId::external("bank-1".to_string()), bank);
        let mut settlement = Settlement::new(
            SettlementId::external("set-1".to_string()),
            "set-1",
            crate::domain::world::SettlementKind::Village,
        );
        settlement.residents.push(NpcId::external("npc-2"));
        state
            .settlements
            .insert(SettlementId::external("set-1".to_string()), settlement);
        let mut npc = Npc::new(NpcId::external("npc-2"), "npc-2");
        npc.arrears = Money::from_copper(20);
        state.npcs.insert(NpcId::external("npc-2"), npc);

        state.engine_tick = TICKS_PER_DAY;
        let mut ctx = context(state.engine_tick);
        step(&mut state, &mut ctx);
        let plans = bank_plans(&ctx);
        assert_eq!(plans.len(), 1, "one loan plan is expected");
        assert_eq!(plans[0].account_id, settlement_treasury_account("set-1"));
        assert_eq!(plans[0].amount, Money::from_copper(20));
    }

    #[test]
    fn the_account_of_the_vault_is_stable() {
        let mut names: BTreeMap<&str, String> = BTreeMap::new();
        names.insert("bank", bank_reserve_account("bank-1"));
        assert_eq!(names["bank"], "bank:bank-1:reserve");
    }
}
