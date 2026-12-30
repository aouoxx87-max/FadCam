//go:build fadcast_internal

package main

// The screen binary does not contain the synthetic fixture.
func (s *session) sendBars() ([]byte, error) { return nil, refused }
