import pytest

from screen_receiver import lan_address


def test_lan_address_accepts_private_networks():
    for value in ("192.168.1.10", "10.0.0.5", "172.16.3.4", "127.0.0.1"):
        assert lan_address(value) == value


def test_lan_address_rejects_public_address():
    with pytest.raises(ValueError):
        lan_address("8.8.8.8")


def test_lan_address_rejects_invalid_input():
    with pytest.raises(ValueError):
        lan_address("not-an-ip")
