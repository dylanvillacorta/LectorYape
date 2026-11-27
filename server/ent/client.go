package ent

import (
	"context"
	"database/sql"

	"entgo.io/ent/dialect"
)

// Option configura el cliente ent.
type Option func(*Client)

// Driver configura el dialect.Driver usado por el cliente ent.
func Driver(d dialect.Driver) Option {
	return func(c *Client) {
		c.driver = d
	}
}

// Client es el stub inicial del cliente ent hasta que B05 agregue esquemas de dominio
// y regenere este paquete con `go generate ./ent`.
type Client struct {
	driver dialect.Driver
}

// NewClient crea un nuevo cliente ent con las opciones indicadas.
func NewClient(opts ...Option) *Client {
	c := &Client{}
	for _, opt := range opts {
		opt(c)
	}
	return c
}

// Close cierra el driver subyacente.
func (c *Client) Close() error {
	if c.driver == nil {
		return nil
	}
	return c.driver.Close()
}

// Tx inicia una nueva transacción en la base de datos.
func (c *Client) Tx(ctx context.Context) (*Tx, error) {
	tx, err := c.driver.Tx(ctx)
	if err != nil {
		return nil, err
	}
	return &Tx{tx: tx}, nil
}

// Tx representa una transacción ent.
type Tx struct {
	tx dialect.Tx
}

// Commit confirma la transacción.
func (t *Tx) Commit() error {
	return t.tx.Commit()
}

// Rollback revierte la transacción.
func (t *Tx) Rollback() error {
	err := t.tx.Rollback()
	if err == sql.ErrTxDone {
		return nil
	}
	return err
}
