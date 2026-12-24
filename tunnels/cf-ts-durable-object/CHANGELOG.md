# tunnel-cf-ts-durable-object

## 0.1.0

- The Orkes tunnel: the relay Orkes and its phone apps meet through, so neither needs an open port. It forwards only end-to-end encrypted bytes, accepts the access tokens its host makes, sends a desktop's push notifications to its phones through Apple's and Google's push services with its host's credentials, and runs on a Cloudflare Durable Object for each token, which sleeps while its connections are quiet.
