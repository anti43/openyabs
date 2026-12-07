//! openYabs Prüf-Tablet Rust Core
//!
//! Provides Argon2id + AES-256-GCM local encryption, encrypted SQLite + photo vault,
//! QR onboarding & CSPRNG device token activation, and `rustls`-based `BridgeClient`
//! implementations for PostgreSQL 15+ and MySQL 8+/MariaDB 10.6+.

pub mod bridge;
pub mod commands;
pub mod crypto;
pub mod qr;
pub mod service;
#[cfg(feature = "app")]
pub mod native;
#[cfg(feature = "app")]
pub mod shell;
pub mod storage;
