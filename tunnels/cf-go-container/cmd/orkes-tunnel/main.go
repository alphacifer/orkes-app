package main

import (
	"context"
	"fmt"
	"log/slog"
	"os"
	"os/signal"
	"syscall"

	"github.com/zgid123/orkes/workspaces/tunnels/cf-go-container/internal/push"
	"github.com/zgid123/orkes/workspaces/tunnels/cf-go-container/internal/relay"
	"github.com/zgid123/orkes/workspaces/tunnels/cf-go-container/internal/tokens"
)

const usage = `usage:
  orkes-tunnel serve
  orkes-tunnel token add <name>
  orkes-tunnel token hash <name> <token>`

func main() {
	if err := run(os.Args[1:]); err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
}

func run(args []string) error {
	switch {
	case len(args) == 1 && args[0] == "serve":
		return serve()
	case len(args) == 3 && args[0] == "token" && args[1] == "add":
		secret, entry, err := tokens.New(args[2])
		if err != nil {
			return err
		}
		fmt.Printf("Token for %s (give it to them; it is not shown again):\n  %s\n", args[2], secret)
		fmt.Printf("Add to the tunnel's TOKENS:\n  %s\n", entry)
		return nil
	case len(args) == 4 && args[0] == "token" && args[1] == "hash":
		fmt.Println(tokens.Entry(args[2], args[3]))
		return nil
	default:
		return fmt.Errorf("%s", usage)
	}
}

func serve() error {
	log := slog.New(slog.NewJSONHandler(os.Stdout, nil))
	set, err := tokens.Parse(os.Getenv("TOKENS"))
	if err != nil {
		return fmt.Errorf("TOKENS: %w", err)
	}
	if len(set) == 0 {
		log.Warn("no tokens: every connection is refused")
	}
	port := os.Getenv("PORT")
	if port == "" {
		port = "8080"
	}
	pushers, err := push.FromEnv(os.Getenv)
	if err != nil {
		return err
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	log.Info("listening", "port", port, "tokens", len(set), "push", len(pushers))
	return relay.New(set, relay.DefaultLimits, log).WithPushers(pushers).ListenAndServe(ctx, ":"+port)
}
